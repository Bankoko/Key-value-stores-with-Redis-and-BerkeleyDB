package site.ycsb.db.berkeleydb;

import com.sleepycat.db.Cursor;
import com.sleepycat.db.Database;
import com.sleepycat.db.DatabaseConfig;
import com.sleepycat.db.DatabaseEntry;
import com.sleepycat.db.DatabaseException;
import com.sleepycat.db.DatabaseType;
import com.sleepycat.db.DeadlockException;
import com.sleepycat.db.Environment;
import com.sleepycat.db.EnvironmentConfig;
import com.sleepycat.db.LockDetectMode;
import com.sleepycat.db.LockMode;
import com.sleepycat.db.OperationStatus;
import com.sleepycat.db.Transaction;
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
 * YCSB client for native Oracle Berkeley DB.
 *
 * <p>This is deliberately <strong>not</strong> Berkeley DB Java Edition. It uses
 * {@code com.sleepycat.db}, whose Java classes call the native Berkeley DB C library
 * through JNI. The database therefore runs embedded in the YCSB JVM while the actual
 * storage engine is the native Berkeley DB library.</p>
 *
 * <p>A YCSB record is stored as one Berkeley DB key/data pair: the key is UTF-8 and
 * the data item is a compact serialization of YCSB's field map.</p>
 *
 * <p>Properties:</p>
 * <ul>
 *   <li>{@code berkeleydb.dir} - environment directory (default {@code /data/bdb}).</li>
 *   <li>{@code berkeleydb.dbname} - database file name stem (default {@code usertable}).</li>
 *   <li>{@code berkeleydb.type} - {@code BTREE} or {@code HASH} (default {@code BTREE}).</li>
 *   <li>{@code berkeleydb.transactional} - enable Berkeley DB transactions (default {@code true}).</li>
 *   <li>{@code berkeleydb.durability} - {@code SYNC}, {@code WRITE_NO_SYNC}, or {@code NO_SYNC}
 *       (default {@code WRITE_NO_SYNC}; used when transactional).</li>
 *   <li>{@code berkeleydb.cachesize} - native Berkeley DB cache size in bytes
 *       (default 64 MiB).</li>
 * </ul>
 */
public class BerkeleyDBClient extends DB {

  public static final String DIR_PROPERTY = "berkeleydb.dir";
  public static final String DIR_DEFAULT = "/data/bdb";
  public static final String DBNAME_PROPERTY = "berkeleydb.dbname";
  public static final String DBNAME_DEFAULT = "usertable";
  public static final String TYPE_PROPERTY = "berkeleydb.type";
  public static final String TYPE_DEFAULT = "BTREE";
  public static final String TRANSACTIONAL_PROPERTY = "berkeleydb.transactional";
  public static final String TRANSACTIONAL_DEFAULT = "true";
  public static final String DURABILITY_PROPERTY = "berkeleydb.durability";
  public static final String DURABILITY_DEFAULT = "WRITE_NO_SYNC";
  public static final String CACHE_SIZE_PROPERTY = "berkeleydb.cachesize";
  public static final String CACHE_SIZE_DEFAULT = "67108864"; // 64 MiB

  private static final Logger LOG = Logger.getLogger(BerkeleyDBClient.class.getName());
  private static final int MAX_RETRIES = 10;

  private static final Object LOCK = new Object();
  private static Environment env;
  private static Database database;
  private static boolean transactional;
  private static DatabaseType databaseType;

  @Override
  public void init() throws DBException {
    synchronized (LOCK) {
      if (env == null) {
        openEnvironment(getProperties());
      }
    }
  }

  /**
   * Nothing is closed per YCSB worker thread because the environment/database handles
   * are shared. A JVM shutdown hook closes them after YCSB has finished measuring.
   */
  @Override
  public void cleanup() throws DBException {
    // Shared handles are closed by the shutdown hook.
  }

  private static void openEnvironment(Properties props) throws DBException {
    String dir = props.getProperty(DIR_PROPERTY, DIR_DEFAULT);
    File home = new File(dir);
    if (!home.exists() && !home.mkdirs()) {
      throw new DBException("Cannot create Berkeley DB directory: " + dir);
    }

    transactional = Boolean.parseBoolean(props.getProperty(TRANSACTIONAL_PROPERTY, TRANSACTIONAL_DEFAULT));
    databaseType = parseDatabaseType(props.getProperty(TYPE_PROPERTY, TYPE_DEFAULT));

    EnvironmentConfig envConfig = new EnvironmentConfig();
    envConfig.setAllowCreate(true);
    envConfig.setInitializeCache(true);

    if (transactional) {
      envConfig.setInitializeLocking(true);
      envConfig.setInitializeLogging(true);
      envConfig.setTransactional(true);
      envConfig.setRunRecovery(true);
      envConfig.setLockDetectMode(LockDetectMode.MINWRITE);
      configureDurability(envConfig, props.getProperty(DURABILITY_PROPERTY, DURABILITY_DEFAULT));
    }

    long cacheSize = Long.parseLong(props.getProperty(CACHE_SIZE_PROPERTY, CACHE_SIZE_DEFAULT));
    envConfig.setCacheSize(cacheSize);

    try {
      env = new Environment(home, envConfig);

      DatabaseConfig dbConfig = new DatabaseConfig();
      dbConfig.setAllowCreate(true);
      dbConfig.setTransactional(transactional);
      dbConfig.setType(databaseType);

      // Native Berkeley DB separates the database file name from an optional
      // logical subdatabase name. YCSB needs only one database, so use one file
      // and no subdatabase.
      String fileName = props.getProperty(DBNAME_PROPERTY, DBNAME_DEFAULT) + ".db";
      database = env.openDatabase(null, fileName, null, dbConfig);
    } catch (Exception e) {
      closeEnvironment();
      throw new DBException("Cannot open native Berkeley DB environment in " + dir, e);
    }

    Runtime.getRuntime().addShutdownHook(new Thread(BerkeleyDBClient::closeEnvironment));
  }

  private static DatabaseType parseDatabaseType(String name) throws DBException {
    switch (name.toUpperCase()) {
    case "BTREE":
      return DatabaseType.BTREE;
    case "HASH":
      return DatabaseType.HASH;
    default:
      throw new DBException("Unknown berkeleydb.type: " + name + " (use BTREE or HASH)");
    }
  }

  private static void configureDurability(EnvironmentConfig config, String name) throws DBException {
    switch (name.toUpperCase()) {
    case "SYNC":
      // Native Berkeley DB's transactional default is synchronous commit.
      break;
    case "WRITE_NO_SYNC":
      config.setTxnWriteNoSync(true);
      break;
    case "NO_SYNC":
      config.setTxnNoSync(true);
      break;
    default:
      throw new DBException("Unknown berkeleydb.durability: " + name
          + " (use SYNC, WRITE_NO_SYNC or NO_SYNC)");
    }
  }

  private static void closeEnvironment() {
    synchronized (LOCK) {
      try {
        if (database != null) {
          database.close();
        }
      } catch (DatabaseException e) {
        LOG.log(Level.WARNING, "Error while closing Berkeley DB database", e);
      } finally {
        database = null;
      }

      try {
        if (env != null) {
          env.close();
        }
      } catch (DatabaseException e) {
        LOG.log(Level.WARNING, "Error while closing Berkeley DB environment", e);
      } finally {
        env = null;
      }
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
      copyFields(decode(entryBytes(value)), fields, result);
      return Status.OK;
    } catch (DatabaseException | IOException e) {
      LOG.log(Level.WARNING, "read failed for key " + key, e);
      return Status.ERROR;
    }
  }

  @Override
  public Status scan(String table, String startkey, int recordcount, Set<String> fields,
                     Vector<HashMap<String, ByteIterator>> result) {
    // YCSB scan semantics require ordered keys. Native BDB's BTREE supports this
    // naturally; HASH does not provide a meaningful key-range scan.
    if (databaseType != DatabaseType.BTREE) {
      LOG.warning("YCSB scan requires berkeleydb.type=BTREE; HASH has no ordered key range");
      return Status.ERROR;
    }

    Cursor cursor = null;
    try {
      cursor = database.openCursor(null, null);
      DatabaseEntry key = keyEntry(startkey);
      DatabaseEntry value = new DatabaseEntry();
      OperationStatus status = cursor.getSearchKeyRange(key, value, LockMode.DEFAULT);
      int count = 0;
      while (status == OperationStatus.SUCCESS && count < recordcount) {
        HashMap<String, ByteIterator> row = new HashMap<>();
        copyFields(decode(entryBytes(value)), fields, row);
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
        try {
          cursor.close();
        } catch (DatabaseException e) {
          LOG.log(Level.FINE, "cursor close failed", e);
        }
      }
    }
  }

  @Override
  public Status update(String table, String key, Map<String, ByteIterator> values) {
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

        Map<String, byte[]> merged = decode(entryBytes(value));
        merged.putAll(changes);
        database.put(txn, keyEntry, new DatabaseEntry(encode(merged)));

        if (txn != null) {
          txn.commit();
        }
        return Status.OK;
      } catch (DeadlockException e) {
        abort(txn);
      } catch (DatabaseException | IOException e) {
        abort(txn);
        LOG.log(Level.WARNING, "update failed for key " + key, e);
        return Status.ERROR;
      }
    }

    LOG.warning("update gave up after " + MAX_RETRIES + " deadlocks for key " + key);
    return Status.ERROR;
  }

  @Override
  public Status insert(String table, String key, Map<String, ByteIterator> values) {
    try {
      DatabaseEntry value = new DatabaseEntry(encode(toBytes(values)));
      OperationStatus status = database.putNoOverwrite(null, keyEntry(key), value);
      return status == OperationStatus.SUCCESS ? Status.OK : Status.ERROR;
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
    } catch (DatabaseException e) {
      LOG.log(Level.FINE, "abort failed", e);
    }
  }

  private static DatabaseEntry keyEntry(String key) {
    return new DatabaseEntry(key.getBytes(StandardCharsets.UTF_8));
  }

  /** Return exactly the bytes represented by a native BDB DatabaseEntry. */
  private static byte[] entryBytes(DatabaseEntry entry) {
    byte[] data = entry.getData();
    int offset = entry.getOffset();
    int size = entry.getSize();
    if (offset == 0 && size == data.length) {
      return data;
    }
    byte[] copy = new byte[size];
    System.arraycopy(data, offset, copy, 0, size);
    return copy;
  }

  private static Map<String, byte[]> toBytes(Map<String, ByteIterator> values) {
    Map<String, byte[]> out = new LinkedHashMap<>();
    for (Map.Entry<String, ByteIterator> entry : values.entrySet()) {
      out.put(entry.getKey(), entry.getValue().toArray());
    }
    return out;
  }

  private static void copyFields(Map<String, byte[]> stored, Set<String> fields,
                                 Map<String, ByteIterator> result) {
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
