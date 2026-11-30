# Why this output

- **Renamed identifier (60).**
  - `orderId` is sent as `paymentRef`, so `order-api → payment-api` gets
    `correlationMapping { orderId → paymentRef }`.
  - `payment-api` sends it to Stripe as `metadata.order_id`.
  - The database column `payment_ref` is the `identifierField` of the write.
- **The propagated header** `X-Correlation-ID` is also on every HTTP call. The business identifier is preferred here
  because it is what the logs index.
- **Inlined (70).** `payment-api http POST /payments` is only called by `order-api`, so it has no workflow of its own.
