# Why this output

- **Entry (20, 70).**
  - The ingress host and the gateway route make `order-gateway http POST /api/orders` reachable from outside, so it
    is the `edge` entry.
  - `shop-web` calls it. A UI is not a workflow system, so it goes in `metadata.calledFrom`.
- **Inlined, not duplicated (70).**
  - The gateway forwards to `order-api http POST /orders`, so that entry is `inlined` and gets no workflow of its own.
  - `shipping-worker message orders.created` consumes a topic that only `order-api` produces, so it is also
    `inlined`.
  - Scanning `ord-order-api` and `ord-shipping-worker` later adds no second workflow.
- **Tracing (40).**
  - Internal method calls (`OrderService`, mappers) are walked and never output.
  - The boundary calls are the Customer 360 lookup, the `sales.orders` insert and the `orders.created` publish.
  - The flow stops at Customer 360 (`external`), and continues through the topic into `shipping-worker`, whose
    `sales.shipments` insert belongs to this workflow too.
- **Protocols and labels (50).**
  - The topic produce is `order-api → Kafka ord-msk`. The consume is `Kafka ord-msk → shipping-worker`, with the
    same topic and the consumer group in `logHints`.
  - Both tables are labels on **one** database system, because they share a host.
- **Correlation (60).**
  - The correlation filter propagates `X-Correlation-ID` on HTTP calls.
  - The order id becomes the Kafka message key and comes back as `orderId` in the consumer.
