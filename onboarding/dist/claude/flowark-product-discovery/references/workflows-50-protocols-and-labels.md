# Protocols, mode and labels

Each connection is `{ from, to, protocol, mode, label }`. `from` and `to` are inventory system names. `label`
says **what is reached**. Tables, topics, buckets and paths live in labels, never as systems.

## Protocol by kind of call

| Call | `protocol` | `mode` | `label` |
|---|---|---|---|
| REST / HTTP | `http` | `sync`; `async` only for fire-and-forget (202 with no wait, webhook push) | `METHOD /path` of the callee: `POST /payments` |
| gRPC | `grpc` | `sync` (streaming: `async`) | `Service/Method` |
| SOAP | `soap` | `sync` | operation: `SubmitClaim` |
| GraphQL | `graphql` | `sync` | `query x` / `mutation y` |
| WebSocket push | `websocket` | `async` | channel |
| Through a service mesh sidecar when the target is not resolvable | `service_mesh` | `sync` | path |
| Database read (SELECT, find, get, query) | `database_read` | `sync` | table, `schema.table` or collection: `sales.orders` |
| Database write (INSERT, UPDATE, DELETE, save, merge, stored procedure that writes) | `database_write` | `sync` | table or procedure: `sales.orders`, `PAY.SETTLE_PKG.POST` |
| Read and write the same table in one flow | two connections, one `database_read` and one `database_write` | | |
| Cache get | `cache_read` | `sync` | key pattern: `customer:{id}` |
| Cache put, evict, increment | `cache_write` | `sync` | key pattern |
| Kafka, MSK, Confluent, Event Hubs through the Kafka protocol | `kafka` | `async` | topic |
| SQS / SNS / Kinesis / EventBridge | `sqs` / `sns` / `kinesis` / `eventbridge` | `async` | queue, topic, stream or bus + detail-type |
| RabbitMQ / IBM MQ / ActiveMQ / generic JMS | `rabbitmq` / `ibm_mq` / `activemq` / `jms` | `async` (request-reply over a queue: `sync`) | exchange + routing key, or queue |
| Azure Service Bus / Event Hubs SDK / Event Grid | `service_bus` / `event_hubs` / `event_grid` | `async` | queue, topic/subscription, hub |
| Google Pub/Sub, NATS, Pulsar, MQTT | `pubsub` / `nats` / `pulsar` / `mqtt` | `async` | topic or subject |
| S3, Blob, GCS read / write | `object_storage_read` / `object_storage_write` | `sync` (`async` for upload-and-forget) | bucket/container + prefix: `ntf-templates/templates/` |
| SFTP, FTP, NFS, shared folder read / write | `file_read` / `file_write` | `sync` | path: `/outbound/settlement/*.csv` |
| E-mail through SMTP | `smtp` | `async` | template or purpose: `order confirmation` |
| Anything else | `other` | as fits | say what it is |

**Direction.** `from` is the system that acts, and `to` is what it acts on.
- For produced messages: producer → broker.
- For consumed messages: broker → consumer. Use the same protocol and topic, mode `async`.
- A read is still `app → database`.

**Labels** come from the code, with variables replaced by names:
- `GET /orders/{id}`, not `GET /orders/123`
- `orders.created`, not `${app.topics.created}`

Resolve placeholders through the configuration. If a value cannot be resolved, keep the placeholder and add an open
question.

## Physical systems

Systems discovery grouped every database, broker and storage endpoint into **one system per physical resource**.
Map each call to the system of its endpoint:
- **A table or schema** on host `orders-db.prd...:5432` maps to `PostgreSQL orders-db`.
- **Any topic** on the bootstrap servers of `ord-msk` maps to `Kafka ord-msk`.
- **Any bucket** in the account and region of `S3 ord (eu-west-1)` maps to that system.

Use `metadata.endpoints` in the inventory to match. When two environments use different hosts for the same
resource, they are already one system.
