# Example 08: the identifier changes name between systems

- `order-api`: `POST /orders/{orderId}/pay` (public, via ingress) calls `PaymentClient.charge`, which sends
  `POST /payments` with body `{ "paymentRef": orderId, "amount": ... }`.
- `payment-api`:
  - stores `payments.payment_ref`
  - calls Stripe `POST /v1/payment_intents` with `metadata[order_id] = paymentRef`
  - answers 201, or 402 when the card is declined

`TracingConfig` in both services propagates `X-Correlation-ID`.
