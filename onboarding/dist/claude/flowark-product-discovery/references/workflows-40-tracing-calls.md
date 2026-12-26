# Tracing: from the entry handler to every boundary call

Start at the handler of the entry point. Walk its code (services, helpers, repositories, clients, listeners)
as deep as needed to find every call that **leaves the system**. Output only those calls.

## What is a boundary call

| Kind | Typical code | Becomes |
|---|---|---|
| Database | JPA repositories and `EntityManager`, `JdbcTemplate`, MyBatis mappers, jOOQ, Hibernate; EF Core `DbContext`; Dapper; SQLAlchemy; Django ORM; Prisma/TypeORM/Sequelize; `database/sql`, GORM; Mongo/Cosmos/DynamoDB clients | a call to the database **system** of that connection (`workflows-50-protocols-and-labels`) |
| Cache | `RedisTemplate`, `@Cacheable` backed by Redis, `IDistributedCache`, `StackExchange.Redis`, `ioredis`, Hazelcast/Memcached clients | a call to the cache system. A purely in-memory cache (Caffeine, `MemoryCache`) is **not** a boundary call. |
| Messaging (produce) | `KafkaTemplate.send`, `StreamBridge.send`, `JmsTemplate`, `RabbitTemplate`, SQS/SNS/Kinesis/EventBridge SDK publish, `ServiceBusSender`, Pub/Sub publisher, outbox insert relayed by CDC | an async call to the broker system, labelled with the topic or queue |
| HTTP, gRPC, SOAP, GraphQL | Feign clients, `RestTemplate`/`WebClient`/`RestClient`, `HttpClient`/`IHttpClientFactory`, Refit, axios/fetch/got, `requests`/`httpx`, Go `http.Client`, generated OpenAPI/gRPC/WSDL clients | a call to the system that owns the host |
| Object storage and files | S3/Blob/GCS clients, SFTP/FTP clients (JSch, SSH.NET, paramiko), NFS mounts written to, `Files.write` to a mounted share | a call to the storage system |
| E-mail and notifications | `JavaMailSender`, SMTP clients, SES/SendGrid/Twilio SDKs | a call to that system (`smtp`, or `http` for SaaS APIs) |

Logging, metrics and tracing calls are **not** boundary calls: loggers, Micrometer, OpenTelemetry, APM agents. Nor
is anything that only reads configuration.

## Following the flow

1. **Into another confirmed repo.** The call targets an internal system (`boundary: internal`, `kind` `service`,
   `worker`, `gateway`...):
   - Add the connection, for example `order-api → payment-api POST /payments`.
   - Find the callee's handler for that exact entry (method + path, gRPC method, SOAP operation) and continue
     tracing there.
   - The callee's own boundary calls belong to this workflow.
   - Resolve hosts as described in `workflows-10-inputs`. Gateways forward: `gateway → service` uses the gateway's route
     table to find the backend path.
2. **Through a topic or queue.**
   - A produced message is an async connection, producer → broker, labelled with the topic.
   - Then look for consumers of that topic **in the product's repos**. For each one, add broker → consumer
     (async, same topic) and continue tracing from that consumer's handler.
   - If nobody in the product consumes it, the flow ends at the broker.
3. **Stop at external systems.** `boundary: external` systems are never followed: other products and SaaS APIs.
   Add the call and stop.
4. **Stop at loops.** If the flow returns to a system and entry already in this workflow (A → B → A callback),
   add the call once and do not trace it again.

## Branches, retries and loops

- **Conditional calls** (`if`, feature flags, strategy patterns, error paths): include every call the entry can
  make. Note the condition in the report, for example "only when amount > 10 000" or "only on fraud score >= 80".
  Calls made only in error handling, such as a compensation or a dead-letter publish, are included and labelled
  with `(on error)` at the end of the label.
- **Fallbacks and circuit breakers** (Resilience4j fallback, Polly, Hystrix): include the fallback call, labelled
  `(fallback)`.
- **Retries:** one connection, not one per attempt.
- **Loops over items:** one connection per distinct target and label, not per item.
- **Async in-process work** (`@Async`, thread pools, `Task.Run`): still part of the flow; trace it. Use mode `async`
  only for broker messages and fire-and-forget remote calls.

## Depth and effort

- Follow method calls across classes and modules of the same repo as deep as needed.
- Reflection, dynamic dispatch and configuration-driven routing: read the configuration (Spring beans, DI
  registrations, route tables) to find the real implementation. When it cannot be decided, list every candidate
  and ask.
- Generated code and shared libraries: when a library from another repo does the call, read the library to find
  the target. The call belongs to the system that runs it.
