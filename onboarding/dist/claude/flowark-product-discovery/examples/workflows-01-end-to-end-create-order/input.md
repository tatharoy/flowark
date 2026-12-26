# Example 01: one public API call, followed end to end across repos and a topic

## Inventory (from systems discovery)

`shop-web` (ui), `order-gateway` (gateway), `order-api`, `shipping-worker` (worker), `PostgreSQL orders-db`,
`Kafka ord-msk`, `Customer API (Customer 360)` (external, other product). Naming style: business.

## Repo `acme/ord-gateway` (Spring Cloud Gateway)

`application.yml`
```yaml
spring.cloud.gateway.routes:
  - id: orders
    uri: http://order-api:8080
    predicates: [ Path=/api/orders/** ]
    filters: [ StripPrefix=1 ]          # /api/orders -> /orders
```
Ingress host `orders.acme.com` points at the gateway. `shop-web` calls `POST /api/orders` (`src/api/orders.ts`).

## Repo `acme/ord-order-api`

`OrderController.java`
```java
@PostMapping("/orders") @Operation(summary = "Create Order")
public ResponseEntity<OrderDto> create(@RequestBody NewOrder body) { return ResponseEntity.status(201).body(service.create(body)); }
```
`OrderService.create`:
- `customerClient.get(body.customerId())`: Feign client `customer` → `${clients.customer.url}` (the Customer 360 host)
- `orderRepository.save(order)`: `@Table(name = "orders", schema = "sales")` on `orders-db`
- `kafkaTemplate.send("orders.created", order.getId(), event)`

`CorrelationFilter` copies `X-Correlation-ID` into MDC and onto every outgoing Feign call.

## Repo `acme/ord-shipping-worker`

```java
@KafkaListener(topics = "orders.created", groupId = "shipping-worker")
void onOrder(OrderCreated e) { shipments.save(new Shipment(e.orderId())); }   // @Table(name="shipments", schema="sales")
```
