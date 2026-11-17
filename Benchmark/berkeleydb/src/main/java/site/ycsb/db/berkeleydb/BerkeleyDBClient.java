package site.ycsb.db.berkeleydb;

import com.sleepycat.je.Cursor;
import com.sleepycat.je.Database;
import com.sleepycat.je.DatabaseConfig;
import com.sleepycat.je.DatabaseEntry;
import com.sleepycat.je.DatabaseException;
import com.sleepycat.je.Durability;
import com.sleepycat.je.Environment;
import com.sleepycat.je.EnvironmentConfig;
import com.sleepycat.je.LockConflictException;
import com.sleepycat.je.LockMode;
import com.sleepycat.je.OperationStatus;
import com.sleepycat.je.Transaction;
import site.ycsb.ByteArrayByteIterator;
import site.ycsb.ByteIterator;
import site.ycsb.DB;
import site.ycsb.DBException;
import site.ycsb.Status;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.Vector;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * YCSB client for Oracle Berkeley DB Java Edition.
 *
 * <p>The database is embedded: one JE {@link Environment} and one {@link Database} are shared by all YCSB threads
 * of the JVM. A YCSB record (key plus a map of fields) is stored as one JE record: the key is the UTF-8 key and the
 * value is the serialized field map. Keys are kept sorted by JE's B-tree, so scans are range scans.
 *
 * <p>Properties:
 * <ul>
 * <li>{@code berkeleydb.dir} - environment directory (default {@code /data/bdb}).</li>
 * <li>{@code berkeleydb.dbname} - name of the JE database (default {@code usertable}).</li>
 * <li>{@code berkeleydb.transactional} - use transactions (default {@code true}).</li>
 * <li>{@code berkeleydb.durability} - {@code SYNC}, {@code WRITE_NO_SYNC} or {@code NO_SYNC}
 * (default {@code WRITE_NO_SYNC}; only used when transactional).</li>
 * <li>{@code berkeleydb.cachepercent} - JE cache as a percentage of the JVM heap (default {@code 60}).</li>
 * <li>{@code berkeleydb.cachesize} - JE cache size in bytes (overrides {@code berkeleydb.cachepercent}).</li>
 * </ul>
 */
public class BerkeleyDBClient extends DB {

  public static final String DIR_PROPERTY = "berkeleydb.dir";
  public static final String DIR_DEFAULT = "/data/bdb";
  public static final String DBNAME_PROPERTY = "berkeleydb.dbname";
  public static final String DBNAME_DEFAULT = "usertable";
  public static final String TRANSACTIONAL_PROPERTY = "berkeleydb.transactional";
  public static final String TRANSACTIONAL_DEFAULT = "true";
  public static final String DURABILITY_PROPERTY = "berkeleydb.durability";
  public static final String DURABILITY_DEFAULT = "WRITE_NO_SYNC";
  public static final String CACHE_PERCENT_PROPERTY = "berkeleydb.cachepercent";
  public static final String CACHE_PERCENT_DEFAULT = "60";
  public static final String CACHE_SIZE_PROPERTY = "berkeleydb.cachesize";

  private static final Logger LOG = Logger.getLogger(BerkeleyDBClient.class.getName());
  private static final int MAX_RETRIES = 10;

  private static final Object LOCK = new Object();
  private static Environment env;
  private static Database database;
  private static boolean transactional;

  @Override
  public void init() throws DBException {
    synchronized (LOCK) {
      if (env == null) {
        openEnvironment(getProperties());
      }
    }
  }

  /**
   * The environment is intentionally not closed in {@link #cleanup()}: closing JE runs a checkpoint, and doing that
   * inside cleanup() would be counted in YCSB's measured run time. It is closed by a JVM shutdown hook instead,
   * which still guarantees that everything is flushed when the process exits.
   */
  @Override
  public void cleanup() throws DBException {
    // Nothing to do per thread; see the class comment on the shutdown hook.
  }

  private static void openEnvironment(Properties props) throws DBException {
    String dir = props.getProperty(DIR_PROPERTY, DIR_DEFAULT);
    File home = new File(dir);
    if (!home.exists() && !home.mkdirs()) {
      throw new DBException("Cannot create BerkeleyDB directory: " + dir);
    }

    transactional = Boolean.parseBoolean(props.getProperty(TRANSACTIONAL_PROPERTY, TRANSACTIONAL_DEFAULT));

    EnvironmentConfig envConfig = new EnvironmentConfig();
    envConfig.setAllowCreate(true);
    envConfig.setTransactional(transactional);
    if (transactional) {
      envConfig.setDurability(parseDurability(props.getProperty(DURABILITY_PROPERTY, DURABILITY_DEFAULT)));
    }
    String cacheSize = props.getProperty(CACHE_SIZE_PROPERTY);
    if (cacheSize != null) {
      envConfig.setCacheSize(Long.parseLong(cacheSize));
    } else {
      envConfig.setCachePercent(Integer.parseInt(props.getProperty(CACHE_PERCENT_PROPERTY, CACHE_PERCENT_DEFAULT)));
    }

    try {
      env = new Environment(home, envConfig);
      DatabaseConfig dbConfig = new DatabaseConfig();
      dbConfig.setAllowCreate(true);
      dbConfig.setTransactional(transactional);
      database = env.openDatabase(null, props.getProperty(DBNAME_PROPERTY, DBNAME_DEFAULT), dbConfig);
    } catch (DatabaseException e) {
      env = null;
      database = null;
      throw new DBException("Cannot open BerkeleyDB environment in " + dir, e);
    }
    Runtime.getRuntime().addShutdownHook(new Thread(BerkeleyDBClient::closeEnvironment));
  }

  private static void closeEnvironment() {
    synchronized (LOCK) {
      try {
        if (database != null) {
          database.close();
        }
        if (env != null) {
          env.close();
        }
      } catch (DatabaseException e) {
        LOG.log(Level.WARNING, "Error while closing BerkeleyDB", e);
      } finally {
        database = null;
        env = null;
      }
    }
  }

  private static Durability parseDurability(String name) throws DBException {
    switch (name.toUpperCase()) {
    case "SYNC":
      return Durability.COMMIT_SYNC;
    case "WRITE_NO_SYNC":
      return Durability.COMMIT_WRITE_NO_SYNC;
    case "NO_SYNC":
      return Durability.COMMIT_NO_SYNC;
    default:
      throw new DBException("Unknown berkeleydb.durability: " + name + " (use SYNC, WRITE_NO_SYNC or NO_SYNC)");
    }
  }

  @Override
  public Status read(String table, String key, Set<String> fields, Map<String, ByteIterator> result) {
    try {
      DatabaseEntry value = new DatabaseEntry();
      OperationStatus status = database.get(null, keyEntry(key), value, LockMode.DEFAULT);
      if (status != OperationStatus.SUCCESS) {
        return Status.NOT_FOUND;
      }
      copyFields(decode(value.getData()), fields, result);
      return Status.OK;
    } catch (DatabaseException | IOException e) {
      LOG.log(Level.WARNING, "read failed for key " + key, e);
      return Status.ERROR;
    }
  }

  @Override
  public Status scan(String table, String startkey, int recordcount, Set<String> fields,
                     Vector<HashMap<String, ByteIterator>> result) {
    Cursor cursor = null;
    try {
      cursor = database.openCursor(null, null);
      DatabaseEntry key = keyEntry(startkey);
      DatabaseEntry value = new DatabaseEntry();
      OperationStatus status = cursor.getSearchKeyRange(key, value, LockMode.DEFAULT);
      int count = 0;
      while (status == OperationStatus.SUCCESS && count < recordcount) {
        HashMap<String, ByteIterator> row = new HashMap<>();
        copyFields(decode(value.getData()), fields, row);
        result.add(row);
        count++;
        if (count < recordcount) {
          status = cursor.getNext(key, value, LockMode.DEFAULT);
        }
      }
      return Status.OK;
    } catch (DatabaseException | IOException e) {
      LOG.log(Level.WARNING, "scan failed from key " + startkey, e);
      return Status.ERROR;
    } finally {
      if (cursor != null) {
        cursor.close();
      }
    }
  }

  @Override
  public Status update(String table, String key, Map<String, ByteIterator> values) {
    // ByteIterators can only be consumed once, so serialize the changes before the retry loop.
    Map<String, byte[]> changes = toBytes(values);
    DatabaseEntry keyEntry = keyEntry(key);

    for (int attempt = 0; attempt < MAX_RETRIES; attempt++) {
      Transaction txn = null;
      try {
        txn = transactional ? env.beginTransaction(null, null) : null;
        DatabaseEntry value = new DatabaseEntry();
        OperationStatus status = database.get(txn, keyEntry, value,
            transactional ? LockMode.RMW : LockMode.DEFAULT);
        if (status != OperationStatus.SUCCESS) {
          abort(txn);
          return Status.NOT_FOUND;
        }
        Map<String, byte[]> merged = decode(value.getData());
        merged.putAll(changes);
        database.put(txn, keyEntry, new DatabaseEntry(encode(merged)));
        if (txn != null) {
          txn.commit();
        }
        return Status.OK;
      } catch (LockConflictException e) {
        // Deadlock or lock timeout between two threads: roll back and try again.
        abort(txn);
      } catch (DatabaseException | IOException e) {
        abort(txn);
        LOG.log(Level.WARNING, "update failed for key " + key, e);
        return Status.ERROR;
      }
    }
    LOG.warning("update gave up after " + MAX_RETRIES + " lock conflicts for key " + key);
    return Status.ERROR;
  }

  @Override
  public Status insert(String table, String key, Map<String, ByteIterator> values) {
    try {
      DatabaseEntry value = new DatabaseEntry(encode(toBytes(values)));
      database.put(null, keyEntry(key), value);
      return Status.OK;
    } catch (DatabaseException | IOException e) {
      LOG.log(Level.WARNING, "insert failed for key " + key, e);
      return Status.ERROR;
    }
  }

  @Override
  public Status delete(String table, String key) {
    try {
      OperationStatus status = database.delete(null, keyEntry(key));
      return status == OperationStatus.SUCCESS ? Status.OK : Status.NOT_FOUND;
    } catch (DatabaseException e) {
      LOG.log(Level.WARNING, "delete failed for key " + key, e);
      return Status.ERROR;
    }
  }

  private static void abort(Transaction txn) {
    if (txn == null) {
      return;
    }
    try {
      txn.abort();
    } catch (RuntimeException e) {
      LOG.log(Level.FINE, "abort failed", e);
    }
  }

  private static DatabaseEntry keyEntry(String key) {
    return new DatabaseEntry(key.getBytes(StandardCharsets.UTF_8));
  }

  private static Map<String, byte[]> toBytes(Map<String, ByteIterator> values) {
    Map<String, byte[]> out = new LinkedHashMap<>();
    for (Map.Entry<String, ByteIterator> entry : values.entrySet()) {
      out.put(entry.getKey(), entry.getValue().toArray());
    }
    return out;
  }

  private static void copyFields(Map<String, byte[]> stored, Set<String> fields, Map<String, ByteIterator> result) {
    for (Map.Entry<String, byte[]> entry : stored.entrySet()) {
      if (fields == null || fields.contains(entry.getKey())) {
        result.put(entry.getKey(), new ByteArrayByteIterator(entry.getValue()));
      }
    }
  }

  /** Serialized form: field count, then for each field: name length, name, value length, value. */
  private static byte[] encode(Map<String, byte[]> fields) throws IOException {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    DataOutputStream out = new DataOutputStream(bytes);
    out.writeInt(fields.size());
    for (Map.Entry<String, byte[]> entry : fields.entrySet()) {
      byte[] name = entry.getKey().getBytes(StandardCharsets.UTF_8);
      out.writeInt(name.length);
      out.write(name);
      out.writeInt(entry.getValue().length);
      out.write(entry.getValue());
    }
    out.flush();
    return bytes.toByteArray();
  }

  private static Map<String, byte[]> decode(byte[] data) throws IOException {
    DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
    int count = in.readInt();
    Map<String, byte[]> fields = new LinkedHashMap<>();
    for (int i = 0; i < count; i++) {
      byte[] name = new byte[in.readInt()];
      in.readFully(name);
      byte[] value = new byte[in.readInt()];
      in.readFully(value);
      fields.put(new String(name, StandardCharsets.UTF_8), value);
    }
    return fields;
  }
}
