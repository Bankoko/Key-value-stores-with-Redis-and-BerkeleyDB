# Key-value stores with Redis and Berkeley DB

Advanced Databases project comparing **Redis**, **native Berkeley DB**, and **PostgreSQL** with a common YCSB-based benchmark.

## Team members

- Chakroune Reda
- Elal-Lati Ilias
- Mehanni Rayane
- Moussaoui Mohamed

## Project overview

The project studies two key-value stores, Redis and Berkeley DB, and uses PostgreSQL as a relational baseline.

The main benchmark uses the same YCSB workload generator for all three systems:

- **Redis** — official YCSB Redis binding
- **PostgreSQL** — YCSB JDBC binding
- **Berkeley DB** — custom YCSB binding for **native Berkeley DB** through `com.sleepycat.db` + JNI

> Berkeley DB Java Edition (`com.sleepycat.je`) is **not** used. The benchmark targets the native Berkeley DB library, consistent with the C and Python examples in this repository.

## Repository structure

```text
.
├── Benchmark/          # Main Redis/PostgreSQL/Berkeley DB YCSB benchmark
│   ├── benchmark/      # Runner and result summarizer
│   └── berkeleydb/     # Custom native Berkeley DB YCSB binding
├── BerkeleyDB/         # Native Berkeley DB notes and C/Python examples
└── Redis/              # Small standalone Redis example
```

## Main benchmark

The benchmark stack is Dockerized. Redis and PostgreSQL run as services, while Berkeley DB is embedded directly in the YCSB benchmark process through JNI.

```text
YCSB benchmark container
├── Redis binding  ───────────────> Redis service
├── JDBC binding   ───────────────> PostgreSQL service
└── custom BDB binding
      └── com.sleepycat.db
            └── JNI
                  └── native Berkeley DB
```

### Start the benchmark environment

```bash
cd Benchmark
docker compose build --no-cache benchmark
docker compose up -d
```

PostgreSQL is exposed on host port **5433** to avoid conflicts with a local PostgreSQL installation. Containers communicate internally with PostgreSQL on `postgres:5432`.

Check the services with:

```bash
docker compose ps
```

### Smoke test: native Berkeley DB

```bash
docker compose exec -e DATABASES=berkeleydb -e RECORDS=1000 -e OPERATIONS=1000 -e THREADS=1 -e WORKLOADS=workloadc -e BDB_TYPE=BTREE benchmark bash /benchmark/run_benchmark.sh
```

### Smoke test: all three systems

```bash
docker compose exec -e DATABASES="berkeleydb redis postgres" -e RECORDS=1000 -e OPERATIONS=1000 -e THREADS=1 -e WORKLOADS=workloadc -e BDB_TYPE=BTREE benchmark bash /benchmark/run_benchmark.sh
```

Generated benchmark output is written to `Benchmark/benchmark/results/` and is ignored by Git.

For benchmark options, Berkeley DB configuration, and additional commands, see [`Benchmark/README.md`](Benchmark/README.md).

## Berkeley DB examples

`BerkeleyDB/` contains notes and examples using the native Berkeley DB API, including:

- C with `<db.h>`
- Python with `berkeleydb.db`
- notes about Berkeley DB structures and installation

## Redis example

`Redis/` contains a small standalone Redis/Python example used to explore basic Redis operations. It is separate from the main YCSB benchmark.
