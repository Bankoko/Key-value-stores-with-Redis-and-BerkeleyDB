import redis

r = redis.Redis(
    host="redis",
    port=6379,
    decode_responses=True
)

# SET user:41:name "Bob"
r.set("user:41:name", "Bob")

# GET user:41:name
print(r.get("user:41:name"))

# SET session:41 "active" EX 60
r.set("session:41", "active", ex=60)

# TTL session:41
print(r.ttl("session:42"))

# DEL user:41:name
# r.delete("user:42:name")