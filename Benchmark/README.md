# Benchmark YCSB : Redis vs PostgreSQL vs BerkeleyDB

## Structure

```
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

The **benchmark** directory is in the "benchmark" container. It contains the  benchmarking results and some scripts.  
The **summarize.py** script takes as argument the directory where the results are stored and create a summarize in a csv file in the results directory. This csv file can be opened in Excel and graphs can be created.  
**docker-compose.yml** contains the benchmark container, a server for Redis (port 6379), Postgre (port 5432) and RedisInsights (client to display Redis results but facultative).  
**Dockerfile** is only used to build the benchmark container (build: . in docker-compose for this service). It installs some clients to interact with the redis and postgres and some tools (Python, Maven, ...). It clones the YCBS projet. Then, we copy the Java binding (from berkeleydb directory) into YCBS. The pom.xml contains dependencies to be installed by Maven.  
**benchmark/run_benchmark.sh** runs YCBS with some parameters

## Commands (from /ycsb-benchmark)

```bash
# 1. Build the image
docker compose build

# 2. Start Redis, PostgreSQL, RedisInsight and benchmark container
docker compose up -d

# 3. Quick test
docker compose exec -e RECORDS=1000 -e OPERATIONS=1000 -e WORKLOADS=workloada benchmark bash /benchmark/run_benchmark.sh

# 4. Full benchmark (by default : 100 000 records, 4 threads, workloads A, B, C)
docker compose exec benchmark bash /benchmark/run_benchmark.sh

# 5. With modified parameters
docker compose exec -e RECORDS=500000 -e OPERATIONS=500000 -e THREADS=8 -e WORKLOADS="workloada workloade" benchmark bash /benchmark/run_benchmark.sh
```

Results are in benchmark/results/. Can even create our own workloads in opt/YCSB/workloads.

## Run it by hand

```bash
docker compose exec benchmark bash
/opt/YCSB/bin/ycsb load berkeleydb -s -P /opt/YCSB/workloads/workloada -p berkeleydb.dir=/data/bdb -p recordcount=1000
/opt/YCSB/bin/ycsb run  berkeleydb -s -P /opt/YCSB/workloads/workloada -p berkeleydb.dir=/data/bdb -p operationcount=1000
```

Remarque : chaque appel à `bin/ycsb` relance Maven pour construire le classpath, ce qui ajoute 15 à 45 s avant le démarrage (ce temps n'est pas inclus dans les mesures).

