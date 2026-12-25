# The identifier and how it travels

During an investigation Flowark searches each system's logs for the transaction's identifier. Help it by saying,
per call, which field carries the identifier and how it is renamed between systems. Fill these only from code you
read. Leave them out when you are not sure. A missing mapping gives a warning in Flowark, never an error.

## Per connection

| Field | What to put | Where to find it |
|---|---|---|
| `request.identifierField` | the field or header in **this call** that identifies the transaction: `orderId`, `X-Correlation-ID`, `paymentRef` | the request DTO or path variable sent; headers set by a client interceptor (`RequestInterceptor`, `DelegatingHandler`, axios interceptors); message key or headers (`ProducerRecord` key, `MessageBuilder.setHeader`) |
| `request.fields` | up to 5 other request fields useful when searching: `amount`, `currency`, `sku` | the request DTO |
| `response.successCodes` / `errorCodes` | HTTP status codes the caller treats as success or failure | `@ResponseStatus`, `ResponseEntity.status(...)`, exception handlers (`@ControllerAdvice`, `ProblemDetails`), the caller's `onStatus` / retry rules |
| `response.responseFields` | up to 5 response fields the caller reads: `status`, `decision` | the response DTO used by the caller |
| `correlationMapping` | `{ "upstreamField": "orderId", "downstreamField": "paymentRef" }` when the identifier changes name between caller and callee | the mapping code: `request.setPaymentRef(order.getId())`, MapStruct mappings, message key assignment |
| `logHints` (messaging only) | `{ "request": { "topic": "orders.created", "consumerGroup": "shipping-worker" } }` on broker → consumer connections | `@KafkaListener(groupId)`, `spring.kafka.consumer.group-id`, subscription names |

## Propagation

- **A correlation header propagated by a filter or interceptor** (Sleuth/Micrometer `traceId`, `X-Correlation-ID`
  copied into MDC and onto outgoing calls): every HTTP connection carries that header as `identifierField`. No
  `correlationMapping` is needed, because the name does not change.
- **A business identifier that is renamed** (orderId → paymentRef → `metadata.order_id` at Stripe): give each hop
  its `correlationMapping`. Use the caller's name as `upstreamField` and the callee's as `downstreamField`.
- **A message key used as the identifier:** `correlationMapping: { "upstreamField": "orderId", "downstreamField":
  "messageKey" }` on producer → broker, and the reverse on broker → consumer.
- **Database writes:** `request.identifierField` is the column holding the identifier, when it is clear (`order_id`).

The workflow's entry identifier is the identifier of the first connection's caller. When the systems inventory has
`metadata.identifierField` for the entry system, prefer that name.
