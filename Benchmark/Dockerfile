FROM eclipse-temurin:11-jdk

# redis-tools / postgresql-client: used by run_benchmark.sh to reset the databases between runs.
# bin/ycsb is launched with "python", so we alias it to python3.
RUN apt-get update \
 && apt-get install -y --no-install-recommends git maven python3 curl redis-tools postgresql-client \
 && ln -sf /usr/bin/python3 /usr/bin/python \
 && rm -rf /var/lib/apt/lists/*

WORKDIR /opt
RUN git clone --depth 1 https://github.com/brianfrankcooper/YCSB.git
WORKDIR /opt/YCSB

# bin/ycsb calls Maven again at run time (to build the classpath), so skip checkstyle there too.
RUN mkdir -p .mvn && echo "-Dcheckstyle.skip=true" > .mvn/maven.config

# --- Custom BerkeleyDB JE binding (YCSB has no official one) ---
COPY berkeleydb /opt/YCSB/berkeleydb
# 1) add the module to the root pom   2) register the "berkeleydb" binding in bin/ycsb
RUN sed -i 's|<module>jdbc</module>|<module>berkeleydb</module>\n    <module>jdbc</module>|' pom.xml \
 && sed -i '/"jdbc" *:/i\    "berkeleydb"   : "site.ycsb.db.berkeleydb.BerkeleyDBClient",' bin/ycsb \
 && grep -n "berkeleydb" pom.xml bin/ycsb

# Build the three bindings. dependency:list also pre-downloads what bin/ycsb needs at run time.
RUN mvn -B -pl berkeleydb,jdbc,redis -am clean package dependency:list \
      -DoutputFile=/tmp/deps.txt -DskipTests

# PostgreSQL JDBC driver, passed to YCSB with -cp (kept outside the source tree).
RUN mkdir -p /opt/drivers \
 && curl -fSL https://repo1.maven.org/maven2/org/postgresql/postgresql/42.7.3/postgresql-42.7.3.jar \
      -o /opt/drivers/postgresql-42.7.3.jar

WORKDIR /benchmark
