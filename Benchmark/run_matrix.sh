#!/usr/bin/env bash
# Run a reproducible YCSB benchmark campaign across record counts and repetitions.
# This script runs on the HOST from the Benchmark/ directory and delegates each
# individual benchmark to benchmark/run_benchmark.sh inside the benchmark container.
set -euo pipefail

DATABASES="${DATABASES:-berkeleydb redis postgres}"
WORKLOADS="${WORKLOADS:-workloadc workloadb workloada}"
SIZES="${SIZES:-1000 10000 100000 1000000}"
OPERATIONS="${OPERATIONS:-100000}"
THREADS="${THREADS:-1}"
REPEATS="${REPEATS:-6}"
WARMUP_RUNS="${WARMUP_RUNS:-1}"

BDB_TYPE="${BDB_TYPE:-BTREE}"
BDB_DURABILITY="${BDB_DURABILITY:-WRITE_NO_SYNC}"
BDB_CACHE_SIZE="${BDB_CACHE_SIZE:-67108864}"

CAMPAIGN_ID="${CAMPAIGN_ID:-$(date +%Y%m%d-%H%M%S)}"
HOST_RESULTS="benchmark/results/${CAMPAIGN_ID}"
CONTAINER_RESULTS="/benchmark/results/${CAMPAIGN_ID}"

if [[ ! -f docker-compose.yml ]]; then
  echo "ERROR: run this script from the Benchmark/ directory." >&2
  exit 1
fi

if ! [[ "$REPEATS" =~ ^[0-9]+$ && "$WARMUP_RUNS" =~ ^[0-9]+$ ]]; then
  echo "ERROR: REPEATS and WARMUP_RUNS must be non-negative integers." >&2
  exit 1
fi
if (( REPEATS < 1 )); then
  echo "ERROR: REPEATS must be at least 1." >&2
  exit 1
fi
if (( WARMUP_RUNS >= REPEATS )); then
  echo "ERROR: WARMUP_RUNS must be smaller than REPEATS." >&2
  exit 1
fi

# Make sure the benchmark service exists and is running before starting a long campaign.
if ! docker compose exec -T benchmark true >/dev/null 2>&1; then
  echo "ERROR: benchmark container is not running. Start the stack with: docker compose up -d" >&2
  exit 1
fi

mkdir -p "$HOST_RESULTS"

# Refuse to silently mix a different configuration into an existing campaign.
CONFIG_FILE="$HOST_RESULTS/config.env"
CURRENT_CONFIG=$(cat <<CFG
DATABASES=$DATABASES
WORKLOADS=$WORKLOADS
SIZES=$SIZES
OPERATIONS=$OPERATIONS
THREADS=$THREADS
REPEATS=$REPEATS
WARMUP_RUNS=$WARMUP_RUNS
BDB_TYPE=$BDB_TYPE
BDB_DURABILITY=$BDB_DURABILITY
BDB_CACHE_SIZE=$BDB_CACHE_SIZE
CFG
)

if [[ -f "$CONFIG_FILE" ]]; then
  if [[ "$(cat "$CONFIG_FILE")" != "$CURRENT_CONFIG" ]]; then
    echo "ERROR: campaign '$CAMPAIGN_ID' already exists with a different configuration." >&2
    echo "Use a new CAMPAIGN_ID, or restore the original settings to resume it." >&2
    exit 1
  fi
else
  printf '%s\n' "$CURRENT_CONFIG" > "$CONFIG_FILE"
fi

# Capture enough environment information to make the experiment reproducible.
if [[ ! -f "$HOST_RESULTS/system_info.txt" ]]; then
  {
    echo "campaign_id=$CAMPAIGN_ID"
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
    echo "--- compose services ---"
    docker compose ps || true
  } > "$HOST_RESULTS/system_info.txt"
fi

echo "Campaign: $CAMPAIGN_ID"
echo "Results:  $HOST_RESULTS"
echo "Databases: [$DATABASES]"
echo "Workloads: [$WORKLOADS]"
echo "Sizes:     [$SIZES]"
echo "Operations per run: $OPERATIONS"
echo "Threads: $THREADS | repetitions: $REPEATS | warm-up repetitions: $WARMUP_RUNS"
echo "BDB: type=$BDB_TYPE durability=$BDB_DURABILITY cache=$BDB_CACHE_SIZE bytes"
echo

for records in $SIZES; do
  if ! [[ "$records" =~ ^[0-9]+$ ]]; then
    echo "ERROR: invalid record count '$records' in SIZES." >&2
    exit 1
  fi

  for rep in $(seq 1 "$REPEATS"); do
    rep_padded=$(printf '%02d' "$rep")
    host_run_dir="$HOST_RESULTS/records_${records}/run_${rep_padded}"
    container_run_dir="$CONTAINER_RESULTS/records_${records}/run_${rep_padded}"

    if [[ -s "$host_run_dir/summary.csv" ]]; then
      echo "[records=$records repetition=$rep/$REPEATS] already complete -> skipping"
      continue
    fi

    mkdir -p "$host_run_dir"
    echo "============================================================"
    echo "[records=$records repetition=$rep/$REPEATS]"
    if (( rep <= WARMUP_RUNS )); then
      echo "This repetition is marked as WARM-UP and will be excluded from aggregate statistics."
    fi

    docker compose exec -T \
      -e DATABASES="$DATABASES" \
      -e WORKLOADS="$WORKLOADS" \
      -e RECORDS="$records" \
      -e OPERATIONS="$OPERATIONS" \
      -e THREADS="$THREADS" \
      -e BDB_TYPE="$BDB_TYPE" \
      -e BDB_DURABILITY="$BDB_DURABILITY" \
      -e BDB_CACHE_SIZE="$BDB_CACHE_SIZE" \
      -e RESULTS="$container_run_dir" \
      benchmark bash /benchmark/run_benchmark.sh
  done
done

echo
echo "All requested repetitions are complete. Aggregating results..."
docker compose exec -T benchmark \
  python3 /benchmark/aggregate_matrix.py "$CONTAINER_RESULTS" "$WARMUP_RUNS"

echo
echo "Campaign complete."
echo "Per-run data:   $HOST_RESULTS/all_runs.csv"
echo "Aggregates:     $HOST_RESULTS/aggregate.csv"
echo "Configuration:  $HOST_RESULTS/config.env"
echo "System details: $HOST_RESULTS/system_info.txt"
