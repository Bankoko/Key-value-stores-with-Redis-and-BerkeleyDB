#include <sys/types.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <db.h>

int main() {
    DB *dbp;
    DB_ENV *envp;
    int ret;

    // 1. Initialize the database handle
    ret = db_create(&dbp, NULL, 0);
    if (ret != 0) {
        fprintf(stderr, "Error creating DB: %s\n", db_strerror(ret));
        return (1);
    }

    // 2. Open the database
    ret = dbp->open(dbp,
                    NULL,
                    "file.db",
                    NULL,
                    DB_BTREE,
                    DB_CREATE,
                    0664);

    if (ret != 0) {
        fprintf(stderr, "Error opening DB: %s\n", db_strerror(ret));
        dbp->close(dbp, 0);
        return (1);
    }

    // 3. Prepare key and data
    DBT key, data;
    memset(&key, 0, sizeof(DBT));
    memset(&data, 0, sizeof(DBT));

    char *key_str = "user_1";
    char *val_str = "Bob";

    key.data = key_str;
    key.size = (u_int32_t)(strlen(key_str) + 1);

    data.data = val_str;
    data.size = (u_int32_t)(strlen(val_str) + 1);

    // 4. Insert data
    ret = dbp->put(dbp, NULL, &key, &data, 0);
    if (ret == 0) {
        printf("Success: Key '%s' inserted with value '%s'!\n", key_str, val_str);
    } else {
        dbp->err(dbp, ret, "Error during put");
    }

    // 5. Close the database
    if (dbp != NULL) {
        dbp->close(dbp, 0);
    }

    return 0;
}