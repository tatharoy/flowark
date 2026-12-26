# Entry points: how a flow starts

An entry point is anything that starts work in a system:
- a request it serves
- a message it consumes
- a time it runs at
- an event, a file or a database change it reacts to
- a command someone runs

Each gets a **type**, and an **endpoint** read according to that type:

| `type` | `endpoint` holds | `method` |
|---|---|---|
| `http` | the path as routed, with path variables in braces: `/orders/{id}` | GET, POST, PUT, DELETE or PATCH (required) |
| `grpc` | `Service/Method`: `PaymentService/Charge` | none |
| `soap` | the operation: `SubmitClaim` | none |
| `graphql` | the query or mutation: `mutation createOrder` | none |
| `websocket` | the path or channel: `/ws/prices` | none |
| `message` | the topic or queue consumed: `orders.created` | none |
| `schedule` | the cron expression or schedule name: `0 2 * * *`, `NIGHTLY_SETTLEMENT` | none |
| `event` | the event source and name: `s3:ObjectCreated ntf-uploads`, `EventBridge rule order-expired` | none |
| `file` | the path or pattern picked up: `/inbound/claims/*.csv` | none |
| `database_trigger` | the table or change stream: `outbox_events`, `cdc.orders` | none |
| `manual` | the job or command: `reprocess-failed-payments` | none |

**HTTP methods.** Flowark knows GET, POST, PUT, DELETE and PATCH. Record other methods (HEAD, OPTIONS) as skip
candidates; they are almost never flows.

## Where to find them

Search first (`search_code` on the markers below), then open the handlers.

### HTTP, gRPC, SOAP, GraphQL, WebSocket

| Stack | Markers | Path |
|---|---|---|
| Spring MVC / WebFlux | `@RestController`, `@Controller` + `@GetMapping`/`@PostMapping`/`@RequestMapping`, functional `RouterFunction` `route(GET("/x"), ...)` | class-level `@RequestMapping` + method mapping; `server.servlet.context-path` / `spring.webflux.base-path`; `spring.mvc.servlet.path` |
| JAX-RS (Jersey, RESTEasy, Quarkus) | `@Path`, `@GET`/`@POST` | `@ApplicationPath` + class `@Path` + method `@Path` |
| Micronaut | `@Controller("/x")`, `@Get` | as annotated |
| ASP.NET Core | `[ApiController]`, `[Route]`, `[HttpGet("x")]`; minimal APIs `app.MapGet("/x", ...)` | route template, `[controller]` replaced by the class name without `Controller` |
| Node | Express/Koa `router.get('/x')`, `app.post`; NestJS `@Controller('x')` + `@Get()`; Fastify `fastify.route` | router mount path + route |
| Python | FastAPI `@app.get("/x")` / `APIRouter(prefix=)`; Flask `@app.route`/Blueprint `url_prefix`; Django `urls.py` `path()` + DRF ViewSets (one entry per action: list, retrieve, create, update, destroy) | prefix + route |
| Go | `http.HandleFunc`, gorilla `r.HandleFunc(...).Methods`, gin/echo/fiber `r.GET` | group prefix + route |
| OpenAPI / Swagger specs | `openapi.yaml`, `swagger.json` in the repo | use as the list and for names (`summary`, `operationId`), but confirm a handler exists |
| API gateway | Kong `routes`, Spring Cloud Gateway `routes`, APIM/Apigee proxies, AWS API Gateway (`AWS::Serverless::Api`, `Events: Type: Api`) | the gateway path is the public entry; the backend path is the hop (`workflows-40-tracing-calls`) |
| gRPC | `.proto` `service X { rpc Y }` + the server implementation | `X/Y` |
| SOAP | WSDL `<operation>`, `@WebService` + `@WebMethod`, WCF `[OperationContract]` | operation name |
| GraphQL | resolvers (`@QueryMapping`, `@MutationMapping`, Apollo `Query`/`Mutation` resolvers) | `query x` / `mutation y` |
| WebSocket | `@MessageMapping`, `@ServerEndpoint`, socket.io `on('x')` | path or channel |

### Messages, schedules, events, files, database changes

| Type | Markers |
|---|---|
| `message` | `@KafkaListener(topics)`, Spring Cloud Stream `Consumer<...>` beans + `spring.cloud.stream.bindings.*-in-*.destination`, `@SqsListener`, `@JmsListener(destination)`, `@RabbitListener(queues)`, EJB MDB `@MessageDriven` + `activationConfig destination`, WebLogic JMS modules, Service Bus `ServiceBusProcessorClient`, Azure Functions `[ServiceBusTrigger]`/`[EventHubTrigger]`/`[KafkaTrigger]`, Lambda `Events: Type: SQS/Kinesis/MSK/DynamoDB`, Celery `@app.task` fed by a queue, Pub/Sub subscribers |
| `schedule` | `@Scheduled(cron=...)` / `fixedRate`, Quartz `JobDetail` + `CronTrigger`, Kubernetes `CronJob` `schedule`, Spring Batch jobs launched by a scheduler, EventBridge Scheduler / `Events: Type: Schedule`, Azure `[TimerTrigger]`, Celery beat, `cron` files, Control-M / Autosys / Airflow DAGs that run the product's job (the job is the entry; the scheduler goes in `metadata.scheduler`) |
| `event` | Lambda `Events: Type: S3/EventBridge/SNS`, Azure `[BlobTrigger]`/`[EventGridTrigger]`, GCP Cloud Functions event triggers, webhook receivers that are fed by a SaaS (also `http`: prefer `http` when there is a path) |
| `file` | Spring Integration `Files.inboundAdapter`, Camel `file:`/`sftp:` consumers, directory watchers, batch jobs reading a landing folder |
| `database_trigger` | Debezium / Kafka Connect source connectors (the table), DB triggers calling out, outbox pollers (`SELECT ... FROM outbox ... FOR UPDATE SKIP LOCKED` on a timer: entry type `database_trigger`, endpoint the table) |
| `manual` | CLI commands (`CommandLineRunner` jobs started by hand, `manage.py` commands, Spring Shell), runbook jobs |

## For every entry, record

- `system`: the inventory name of the system that serves it, and the repo and path of the handler
- `type`, `method`, `endpoint`
- a name hint: OpenAPI `summary` / `operationId`, the handler method name, the job name
- **who reaches it** (`workflows-70-naming-and-grouping`):
  - an ingress or public route
  - gateway routes pointing at it
  - clients in other repos that call its path
  - producers of the topic it consumes
  - a schedule, which is always external
- **skip candidate or not** (`workflows-30-admin-and-health`)
