#!/usr/bin/env bash
# Run one benchmark case: reset + load once, then execute the same YCSB workload N times.
# Intended to be called inside the benchmark container by run_project_benchmark.sh.
set -euo pipefail

DATABASE="${DATABASE:?DATABASE is required}"
WORKLOAD="${WORKLOAD:?WORKLOAD is required}"
RECORDS="${RECORDS:?RECORDS is required}"
OPERATIONS="${OPERATIONS:-100000}"
THREADS="${THREADS:-1}"
REPEATS="${REPEATS:-6}"
RESULTS="${RESULTS:?RESULTS is required}"
EXPERIMENT="${EXPERIMENT:-unspecified}"

YCSB=/opt/YCSB/bin/ycsb
WORKLOAD_DIR=/opt/YCSB/workloads
BDB_DIR="${BDB_DIR:-/data/bdb}"
BDB_DURABILITY="${BDB_DURABILITY:-WRITE_NO_SYNC}"
BDB_TYPE="${BDB_TYPE:-BTREE}"
BDB_CACHE_SIZE="${BDB_CACHE_SIZE:-67108864}"
PG_JAR=/opt/drivers/postgresql-42.7.3.jar

case "$DATABASE" in
  redis|postgres|berkeleydb) ;;
  *) echo "ERROR: unsupported database '$DATABASE'" >&2; exit 1 ;;
esac

if ! [[ "$RECORDS" =~ ^[0-9]+$ && "$OPERATIONS" =~ ^[0-9]+$ && "$THREADS" =~ ^[0-9]+$ && "$REPEATS" =~ ^[0-9]+$ ]]; then
  echo "ERROR: RECORDS, OPERATIONS, THREADS and REPEATS must be positive integers." >&2
  exit 1
fi
if (( RECORDS < 1 || OPERATIONS < 1 || THREADS < 1 || REPEATS < 1 )); then
  echo "ERROR: RECORDS, OPERATIONS, THREADS and REPEATS must be >= 1." >&2
  exit 1
fi
if [[ ! -f "$WORKLOAD_DIR/$WORKLOAD" ]]; then
  echo "ERROR: YCSB workload '$WORKLOAD' does not exist." >&2
  exit 1
fi

# A completed case is safe to skip. An incomplete case is restarted from scratch,
# because update workloads may already have changed the database state.
if [[ -f "$RESULTS/.complete" ]]; then
  echo "Case already complete -> skipping: $RESULTS"
  exit 0
fi
if [[ -d "$RESULTS" ]]; then
  rm -rf "$RESULTS"
fi
mkdir -p "$RESULTS"

cat > "$RESULTS/case.env" <<CFG
experiment=$EXPERIMENT
records=$RECORDS
database=$DATABASE
workload=$WORKLOAD
operations=$OPERATIONS
threads=$THREADS
repeats=$REPEATS
bdb_type=$([[ "$DATABASE" == "berkeleydb" ]] && printf '%s' "$BDB_TYPE" || printf '%s' "")
bdb_durability=$([[ "$DATABASE" == "berkeleydb" ]] && printf '%s' "$BDB_DURABILITY" || printf '%s' "service_default")
bdb_cache_size=$([[ "$DATABASE" == "berkeleydb" ]] && printf '%s' "$BDB_CACHE_SIZE" || printf '%s' "")
CFG

cd /opt/YCSB

reset_db() {
  case "$DATABASE" in
    redis)
      redis-cli -h redis FLUSHALL >/dev/null
      ;;
    postgres)
      PGPASSWORD=password psql -h postgres -U postgres -d ycsb -q -v ON_ERROR_STOP=1 \
        -c "DROP TABLE IF EXISTS usertable" \
        -c "CREATE TABLE usertable (YCSB_KEY VARCHAR(255) PRIMARY KEY,
              FIELD0 TEXT, FIELD1 TEXT, FIELD2 TEXT, FIELD3 TEXT, FIELD4 TEXT,
              FIELD5 TEXT, FIELD6 TEXT, FIELD7 TEXT, FIELD8 TEXT, FIELD9 TEXT)"
      ;;
    berkeleydb)
      mkdir -p "$BDB_DIR"
      rm -rf "$BDB_DIR"/*
      ;;
  esac
}

run_ycsb() { # load|run  output_directory
  local phase="$1" output_dir="$2" binding
  local args=(-s -P "$WORKLOAD_DIR/$WORKLOAD"
              -p "recordcount=$RECORDS" -p "operationcount=$OPERATIONS" -threads "$THREADS")

  case "$DATABASE" in
    redis)
      binding=redis
      args+=(-p redis.host=redis -p redis.port=6379)
      ;;
    postgres)
      binding=jdbc
      args+=(-cp "$PG_JAR" -p db.driver=org.postgresql.Driver
             -p db.url=jdbc:postgresql://postgres:5432/ycsb
             -p db.user=postgres -p db.passwd=password)
      ;;
    berkeleydb)
      binding=berkeleydb
      args+=(-p "berkeleydb.dir=$BDB_DIR" -p "berkeleydb.type=$BDB_TYPE"
             -p "berkeleydb.durability=$BDB_DURABILITY"
             -p "berkeleydb.cachesize=$BDB_CACHE_SIZE")
      ;;
  esac

  mkdir -p "$output_dir"
  local out="$output_dir/${DATABASE}_${WORKLOAD}_${phase}"
  echo "  -> $phase $DATABASE $WORKLOAD"
  "$YCSB" "$phase" "$binding" "${args[@]}" >"$out.txt" 2>"$out.log" || {
    echo "FAILED: see $out.log" >&2
    tail -n 30 "$out.log" >&2 || true
    exit 1
  }
  python3 /benchmark/summarize.py "$output_dir" >/dev/null
}

echo "============================================================"
echo "Experiment: $EXPERIMENT"
echo "Database:   $DATABASE"
echo "Workload:   $WORKLOAD"
echo "Records:    $RECORDS"
echo "Operations: $OPERATIONS per execution"
echo "Threads:    $THREADS"
echo "Executions: $REPEATS (load happens once before them)"
if [[ "$DATABASE" == "berkeleydb" ]]; then
  echo "BDB:         type=$BDB_TYPE durability=$BDB_DURABILITY cache=$BDB_CACHE_SIZE bytes"
fi

reset_db
run_ycsb load "$RESULTS/load"

for rep in $(seq 1 "$REPEATS"); do
  rep_padded=$(printf '%02d' "$rep")
  echo "  -> execution $rep/$REPEATS"
  run_ycsb run "$RESULTS/run_${rep_padded}"
done

touch "$RESULTS/.complete"
echo "Case complete: $RESULTS"
