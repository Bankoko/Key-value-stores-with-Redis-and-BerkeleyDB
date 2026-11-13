import redis

r = redis.Redis(
    host="redis",
    port=6379,
    decode_responses=True
)

# SET user:42:name "Alice"
r.set("user:42:name", "Alice")

# GET user:42:name
print(r.get("user:42:name"))

# SET session:42 "active" EX 60
r.set("session:42", "active", ex=60)

# TTL session:42
print(r.ttl("session:42"))

# DEL user:42:name
r.delete("user:42:name")