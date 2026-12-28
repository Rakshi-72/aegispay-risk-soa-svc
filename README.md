# aegispay-risk-soa-svc

Independent **SOA** (pure synchronous gRPC + REST admin, **zero Kafka**) fraud scoring microservice (`risk_db`, HTTP `:8083`, gRPC `:9001`).

- Declarative YAML-to-Java Rule AST (`default-rules.yaml`, zero `eval()`).
- L1 Caffeine + L2 Redis two-tier cache with stampede guard & Redis Pub/Sub invalidation.
- Atomic Redis Lua sliding-window velocity counter (`RedisScripts.SLIDING_WINDOW_RATE_LIMIT_LUA`).
- Build-time (`aegis.sdk.arch=SOA`) and ArchUnit guards enforce zero Kafka dependencies.

```powershell
mvn -B -ntp clean verify
```
