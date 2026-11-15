# Key value stores with Redis and BerkeleyDB

## Team members:     
Chakroune Reda  
Elal-Lati Ilias   
Mehanni Rayane    
Moussaoui Mohamed    


## Redis
```  
cd Redis  
docker compose up -d --build  
docker exec -it benchmark bash  
python main.py  
  
ps aux | grep redis  
sudo cat /proc/133072/maps  
```