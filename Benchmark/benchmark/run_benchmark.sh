#!/usr/bin/env bash
# Runs YCSB (load + run) for Redis, PostgreSQL and BerkeleyDB, then writes a summary CSV.
# Everything can be overridden with environment variables, e.g.:
#   RECORDS=500000 OPERATIONS=500000 THREADS=8 WORKLOADS="workloada workloade" ./run_benchmark.sh
set -euo pipefail

RECORDS="${RECORDS:-100000}"
OPERATIONS="${OPERATIONS:-100000}"
THREADS="${THREADS:-4}"
WORKLOADS="${WORKLOADS:-workloada workloadb workloadc}"
DATABASES="${DATABASES:-redis postgres berkeleydb}"
RESULTS="${RESULTS:-/benchmark/results/$(date +%Y%m%d-%H%M%S)}"

YCSB=/opt/YCSB/bin/ycsb
WORKLOAD_DIR=/opt/YCSB/workloads
BDB_DIR="${BDB_DIR:-/data/bdb}"
# SYNC = fsync on every commit (like PostgreSQL's default), WRITE_NO_SYNC = write to the OS but fsync later
# (closer to Redis appendfsync everysec), NO_SYNC = fastest.
BDB_DURABILITY="${BDB_DURABILITY:-WRITE_NO_SYNC}"
BDB_TYPE="${BDB_TYPE:-BTREE}"
BDB_CACHE_SIZE="${BDB_CACHE_SIZE:-67108864}" # 64 MiB
PG_JAR=/opt/drivers/postgresql-42.7.3.jar

mkdir -p "$RESULTS"
# bin/ycsb calls Maven in the current directory to build its classpath, so it must run from the YCSB tree.
cd /opt/YCSB
echo "Results in $RESULTS"
echo "records=$RECORDS operations=$OPERATIONS threads=$THREADS workloads=[$WORKLOADS] databases=[$DATABASES]"
echo "berkeleydb.type=$BDB_TYPE berkeleydb.durability=$BDB_DURABILITY berkeleydb.cachesize=$BDB_CACHE_SIZE"

reset_db() {
  case "$1" in
    redis)
      redis-cli -h redis FLUSHALL > /dev/null
      ;;
    postgres)
      PGPASSWORD=password psql -h postgres -U postgres -d ycsb -q -v ON_ERROR_STOP=1 \
        -c "DROP TABLE IF EXISTS usertable" \
        -c "CREATE TABLE usertable (YCSB_KEY VARCHAR(255) PRIMARY KEY,
              FIELD0 TEXT, FIELD1 TEXT, FIELD2 TEXT, FIELD3 TEXT, FIELD4 TEXT,
              FIELD5 TEXT, FIELD6 TEXT, FIELD7 TEXT, FIELD8 TEXT, FIELD9 TEXT)"
      ;;
    berkeleydb)
      rm -rf "$BDB_DIR"/*
      ;;
  esac
}

run_ycsb() { # $1 = load|run   $2 = database   $3 = workload
  local phase="$1" db="$2" workload="$3" binding
  local args=(-s -P "$WORKLOAD_DIR/$workload"
              -p "recordcount=$RECORDS" -p "operationcount=$OPERATIONS" -threads "$THREADS")
  case "$db" in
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
             -p "berkeleydb.durability=$BDB_DURABILITY" -p "berkeleydb.cachesize=$BDB_CACHE_SIZE")
      ;;
    *)
      echo "Unknown database: $db" >&2; exit 1
      ;;
  esac
  local out="$RESULTS/${db}_${workload}_${phase}"
  echo "  -> $phase $db $workload"
  "$YCSB" "$phase" "$binding" "${args[@]}" > "$out.txt" 2> "$out.log" \
    || { echo "FAILED: see $out.log" >&2; tail -n 20 "$out.log" >&2; exit 1; }
}

for workload in $WORKLOADS; do
  for db in $DATABASES; do
    echo "[$workload / $db]"
    reset_db "$db"
    run_ycsb load "$db" "$workload"
    run_ycsb run "$db" "$workload"
  done
done

python3 /benchmark/summarize.py "$RESULTS"
