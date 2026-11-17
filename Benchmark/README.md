# Benchmark YCSB: Redis vs PostgreSQL vs native Berkeley DB

This benchmark uses one YCSB driver for all three systems:

- Redis: YCSB Redis binding
- PostgreSQL: YCSB JDBC binding
- Berkeley DB: custom binding using `com.sleepycat.db` + JNI + native Berkeley DB 5.3

**Important:** this is native Berkeley DB, not Berkeley DB Java Edition (`com.sleepycat.je`).
The benchmark container installs Ubuntu's `libdb5.3-java`, which provides `/usr/share/java/db.jar`
and the JNI/native Berkeley DB runtime. During the image build, `db.jar` is registered in Maven's
local repository as `com.sleepycat:db-native:5.3.28` so the custom YCSB module can compile normally.

## Structure

```text
Dockerfile
docker-compose.yml
berkeleydb/
  pom.xml
  src/main/java/site/ycsb/db/berkeleydb/BerkeleyDBClient.java
  src/main/java/site/ycsb/db/berkeleydb/package-info.java
benchmark/
  run_benchmark.sh
  summarize.py
```

Berkeley DB data is stored in the Docker volume mounted at `/data/bdb`.
The native binding supports `BTREE` and `HASH` through the `BDB_TYPE` environment variable.
YCSB range scans require ordered keys, so use `BTREE` for workloads containing scans (for example workload E).

## Commands

```bash
# 1. Rebuild because the Berkeley DB implementation changed from JE to native BDB
docker compose build --no-cache benchmark

# 2. Start services
docker compose up -d

# 3. Quick native-BDB test (BTREE)
docker compose exec \
  -e RECORDS=1000 \
  -e OPERATIONS=1000 \
  -e THREADS=1 \
  -e WORKLOADS=workloadc \
  -e BDB_TYPE=BTREE \
  benchmark bash /benchmark/run_benchmark.sh

# 4. Default benchmark (A, B, C; 100k records; 4 threads)
docker compose exec benchmark bash /benchmark/run_benchmark.sh

# 5. Benchmark BDB Hash for point workloads A/B/C
docker compose exec \
  -e BDB_TYPE=HASH \
  -e WORKLOADS="workloada workloadb workloadc" \
  benchmark bash /benchmark/run_benchmark.sh

# 6. Example with modified parameters
docker compose exec \
  -e RECORDS=500000 \
  -e OPERATIONS=500000 \
  -e THREADS=8 \
  -e BDB_TYPE=BTREE \
  -e WORKLOADS="workloada workloadb" \
  benchmark bash /benchmark/run_benchmark.sh
```

Results are written under `benchmark/results/`.

## Run Berkeley DB by hand

```bash
docker compose exec benchmark bash

/opt/YCSB/bin/ycsb load berkeleydb \
  -s \
  -P /opt/YCSB/workloads/workloadc \
  -p berkeleydb.dir=/data/bdb \
  -p berkeleydb.type=BTREE \
  -p berkeleydb.durability=WRITE_NO_SYNC \
  -p recordcount=1000

/opt/YCSB/bin/ycsb run berkeleydb \
  -s \
  -P /opt/YCSB/workloads/workloadc \
  -p berkeleydb.dir=/data/bdb \
  -p berkeleydb.type=BTREE \
  -p berkeleydb.durability=WRITE_NO_SYNC \
  -p recordcount=1000 \
  -p operationcount=1000
```

## Berkeley DB configuration

- `berkeleydb.type=BTREE|HASH` (default `BTREE`)
- `berkeleydb.transactional=true|false` (default `true`)
- `berkeleydb.durability=SYNC|WRITE_NO_SYNC|NO_SYNC` (default `WRITE_NO_SYNC`)
- `berkeleydb.cachesize=<bytes>` (default `67108864`, i.e. 64 MiB)

For write-performance comparisons, document the durability configuration of all three DBMSs. `SYNC`,
`WRITE_NO_SYNC`, and `NO_SYNC` do not provide the same durability guarantees.
