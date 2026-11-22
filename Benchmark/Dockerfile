FROM eclipse-temurin:11-jdk-jammy

# Redis/PostgreSQL clients are used by run_benchmark.sh.
# Native Berkeley DB Java API consists of the Java classes (db.jar) plus a JNI library.
# Install both explicitly. The JNI library lives in an architecture-specific directory
# (for example /usr/lib/x86_64-linux-gnu), which is not necessarily in java.library.path.
# Symlink it into /usr/lib, which is in the JVM search path in this image.
RUN apt-get update \
 && apt-get install -y --no-install-recommends \
      git maven python3 python3-pandas python3-matplotlib \
      curl redis-tools postgresql-client \
      libdb5.3-java libdb5.3-java-jni \
 && ln -sf /usr/bin/python3 /usr/bin/python \
 && test -f /usr/share/java/db.jar \
 && jar tf /usr/share/java/db.jar | grep -q 'com/sleepycat/db/Database.class' \
 && JNI_LIB="$(dpkg -L libdb5.3-java-jni | grep '/libdb_java-5.3.so$' | head -n 1)" \
 && test -n "$JNI_LIB" \
 && ln -sf "$JNI_LIB" /usr/lib/libdb_java-5.3.so \
 && test -e /usr/lib/libdb_java-5.3.so \
 && rm -rf /var/lib/apt/lists/*

WORKDIR /opt
RUN git clone --depth 1 https://github.com/brianfrankcooper/YCSB.git
WORKDIR /opt/YCSB

# bin/ycsb calls Maven again at run time (to build the classpath), so skip checkstyle there too.
RUN mkdir -p .mvn && echo "-Dcheckstyle.skip=true" > .mvn/maven.config

# Debian/Ubuntu ships native Berkeley DB's Java API as /usr/share/java/db.jar rather
# than as a Maven Central artifact. Register that jar in this image's local Maven repo.
RUN mvn -B install:install-file \
      -Dfile=/usr/share/java/db.jar \
      -DgroupId=com.sleepycat \
      -DartifactId=db-native \
      -Dversion=5.3.28 \
      -Dpackaging=jar \
      -DgeneratePom=true

# --- Custom native Berkeley DB binding (YCSB has no official one) ---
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
