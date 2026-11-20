#!/usr/bin/env bash
# Final project benchmark aligned with the assignment:
#   1) scale one representative application workload from 1K to 1M objects;
#   2) small A/B/C workload-characteristic comparison at 10K;
#   3) small Berkeley DB durability comparison at 10K.
# Each case loads its dataset once, then executes the workload six times.
# Execution 1 is treated as warm-up; executions 2-6 are aggregated.
set -euo pipefail

SIZES="${SIZES:-1000 10000 100000 1000000}"
OPERATIONS="${OPERATIONS:-100000}"
REPEATS="${REPEATS:-6}"
WARMUP_RUNS="${WARMUP_RUNS:-1}"
THREADS="${THREADS:-1}"
BDB_CACHE_SIZE="${BDB_CACHE_SIZE:-67108864}"
SUITE_ID="${SUITE_ID:-project-$(date +%Y%m%d-%H%M%S)}"
HOST_ROOT="benchmark/results/${SUITE_ID}"
CONTAINER_ROOT="/benchmark/results/${SUITE_ID}"

if [[ ! -f docker-compose.yml ]]; then
  echo "ERROR: run this script from the Benchmark/ directory." >&2
  exit 1
fi
if ! docker compose exec -T benchmark true >/dev/null 2>&1; then
  echo "ERROR: benchmark container is not running. Start it with: docker compose up -d" >&2
  exit 1
fi
if ! [[ "$OPERATIONS" =~ ^[0-9]+$ && "$REPEATS" =~ ^[0-9]+$ && "$WARMUP_RUNS" =~ ^[0-9]+$ && "$THREADS" =~ ^[0-9]+$ ]]; then
  echo "ERROR: OPERATIONS, REPEATS, WARMUP_RUNS and THREADS must be integers." >&2
  exit 1
fi
if (( REPEATS < 2 || WARMUP_RUNS < 1 || WARMUP_RUNS >= REPEATS )); then
  echo "ERROR: use REPEATS>=2 and 1<=WARMUP_RUNS<REPEATS." >&2
  exit 1
fi

mkdir -p "$HOST_ROOT"

CONFIG=$(cat <<CFG
SIZES=$SIZES
OPERATIONS=$OPERATIONS
REPEATS=$REPEATS
WARMUP_RUNS=$WARMUP_RUNS
THREADS=$THREADS
BDB_CACHE_SIZE=$BDB_CACHE_SIZE
CFG
)
if [[ -f "$HOST_ROOT/suite_config.env" ]]; then
  if [[ "$(cat "$HOST_ROOT/suite_config.env")" != "$CONFIG" ]]; then
    echo "ERROR: suite '$SUITE_ID' exists with different settings." >&2
    echo "Use the original settings to resume, or choose a new SUITE_ID." >&2
    exit 1
  fi
else
  printf '%s\n' "$CONFIG" >"$HOST_ROOT/suite_config.env"
fi

if [[ ! -f "$HOST_ROOT/system_info.txt" ]]; then
  {
    echo "suite_id=$SUITE_ID"
    echo "started_at=$(date --iso-8601=seconds)"
    echo "git_commit=$(git rev-parse HEAD 2>/dev/null || echo unknown)"
    if git diff --quiet --ignore-submodules HEAD 2>/dev/null; then
      echo "git_worktree=clean"
    else
      echo "git_worktree=dirty"
    fi
    echo
    echo "--- host ---"
    uname -a || true
    echo
    command -v lscpu >/dev/null && lscpu || true
    echo
    command -v free >/dev/null && free -h || true
    echo
    echo "--- docker ---"
    docker --version || true
    docker compose version || true
    echo
    docker compose ps || true
  } >"$HOST_ROOT/system_info.txt"
fi

cat >"$HOST_ROOT/README.txt" <<TXT
Final project benchmark
=======================

Main experiment: size scaling
-----------------------------
YCSB workload B (95% reads / 5% updates)
Redis, native Berkeley DB BTREE (WRITE_NO_SYNC), PostgreSQL baseline
Sizes: $SIZES objects
Operations per execution: $OPERATIONS
Threads: $THREADS
Each database is loaded once for each size, then the workload is executed $REPEATS times.
Execution(s) 1..$WARMUP_RUNS are warm-up; the remaining executions are averaged.

Supplement 1: workload characteristics at 10K
----------------------------------------------
Workload A (50% read / 50% update) and workload C (100% read) are run at 10K.
Workload B at 10K is reused from the main experiment, avoiding duplicate work.

Supplement 2: Berkeley DB durability at 10K
--------------------------------------------
Berkeley DB BTREE + SYNC is run on workload A.
The WRITE_NO_SYNC workload-A baseline is reused from Supplement 1.
Redis uses the repository's current AOF configuration; PostgreSQL uses its current
default commit/WAL settings. These do not imply identical durability semantics.

Output files at suite root
--------------------------
all_runs.csv       every execution, including warm-up and load rows
aggregate.csv      means/stdev over non-warm-up RUN executions
main_scaling.csv   ready-to-use main 1K/10K/100K/1M comparison
workload_mix.csv   ready-to-use 10K A/B/C comparison
durability.csv     ready-to-use 10K workload-A durability/context comparison
TXT

run_case() {
  local experiment="$1" records="$2" db="$3" workload="$4" durability="$5"
  local case_name="${experiment}/records_${records}/${db}/${workload}"
  if [[ "$db" == "berkeleydb" ]]; then
    case_name+="/${durability}"
  fi
  local host_case="$HOST_ROOT/$case_name"
  local container_case="$CONTAINER_ROOT/$case_name"

  if [[ -f "$host_case/.complete" ]]; then
    echo "[skip] $case_name"
    return
  fi

  docker compose exec -T \
    -e EXPERIMENT="$experiment" \
    -e DATABASE="$db" \
    -e WORKLOAD="$workload" \
    -e RECORDS="$records" \
    -e OPERATIONS="$OPERATIONS" \
    -e THREADS="$THREADS" \
    -e REPEATS="$REPEATS" \
    -e RESULTS="$container_case" \
    -e BDB_TYPE=BTREE \
    -e BDB_DURABILITY="$durability" \
    -e BDB_CACHE_SIZE="$BDB_CACHE_SIZE" \
    benchmark bash /benchmark/run_repeated_case.sh
}

echo "Final project benchmark: $SUITE_ID"
echo "Results: $HOST_ROOT"
echo "Main sizes: [$SIZES]"
echo "Operations/execution: $OPERATIONS | executions/case: $REPEATS | warm-up: $WARMUP_RUNS | threads: $THREADS"
echo

echo "################################################################"
echo "# 1/3 MAIN: workload B scaling (1K -> 1M)"
echo "################################################################"
for records in $SIZES; do
  if ! [[ "$records" =~ ^[0-9]+$ ]]; then
    echo "ERROR: invalid size '$records'" >&2
    exit 1
  fi
  for db in berkeleydb redis postgres; do
    run_case main_scaling "$records" "$db" workloadb WRITE_NO_SYNC
  done
done

echo
echo "################################################################"
echo "# 2/3 SUPPLEMENT: workload A/B/C characteristics at 10K"
echo "#     (B is already available from the main experiment)"
echo "################################################################"
for workload in workloada workloadc; do
  for db in berkeleydb redis postgres; do
    run_case workload_mix 10000 "$db" "$workload" WRITE_NO_SYNC
  done
done

echo
echo "################################################################"
echo "# 3/3 SUPPLEMENT: Berkeley DB SYNC on workload A at 10K"
echo "################################################################"
run_case bdb_sync 10000 berkeleydb workloada SYNC

echo
echo "All benchmark cases complete. Aggregating..."
docker compose exec -T benchmark \
  python3 /benchmark/aggregate_project.py "$CONTAINER_ROOT" "$WARMUP_RUNS"

echo
echo "============================================================"
echo "FINAL BENCHMARK COMPLETE"
echo "Suite:            $HOST_ROOT"
echo "All runs:         $HOST_ROOT/all_runs.csv"
echo "All aggregates:   $HOST_ROOT/aggregate.csv"
echo "Main scaling:     $HOST_ROOT/main_scaling.csv"
echo "A/B/C comparison: $HOST_ROOT/workload_mix.csv"
echo "Durability:       $HOST_ROOT/durability.csv"
echo
echo "To resume after interruption:"
echo "  SUITE_ID=$SUITE_ID ./run_project_benchmark.sh"
