from berkeleydb import db

def test_berkeleydb():
    print("Ouverture/Création de la base de données...")
    
    # Initialize the database
    database = db.DB()
    
    # Open the db named "test.db"
    database.open('test.db', None, db.DB_BTREE, db.DB_CREATE)
    
    # Write key/value (in bytes)
    print("Insert a key...")
    database.put(b'Hello', b' World')
    
    # Read value of a key
    valeur = database.get(b'Hello')
    print(f"Value read from the db : {valeur.decode('utf-8')}")
    
    # Close the db
    database.close()
    print("Test succeeded")

if __name__ == '__main__':
    test_berkeleydb()