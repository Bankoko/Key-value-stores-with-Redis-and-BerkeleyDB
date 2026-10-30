from berkeleydb import db

def test_berkeleydb():
    print("Ouverture/Création de la base de données...")
    
    # Initialisation de la base de données
    database = db.DB()
    
    # Ouvre une base de données nommée "test.db" (créée si elle n'existe pas)
    database.open('test.db', None, db.DB_BTREE, db.DB_CREATE)
    
    # Écriture d'une donnée (clé / valeur en bytes)
    print("Insertion d'une clé...")
    database.put(b'bonjour', b'Monde de Berkeley DB !')
    
    # Lecture de la donnée
    valeur = database.get(b'bonjour')
    print(f"Valeur lue depuis la base : {valeur.decode('utf-8')}")
    
    # Fermeture de la base
    database.close()
    print("Test réussi avec succès !")

if __name__ == '__main__':
    test_berkeleydb()