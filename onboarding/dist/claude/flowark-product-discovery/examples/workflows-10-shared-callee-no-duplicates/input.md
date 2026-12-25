# Example 10: one internal API called from two repos

- Repo `acme/abc-order-api`: `POST /orders` (public, via ingress). It calls `def-payment-api` `POST /payments`
  through `PaymentClient`.
- Repo `acme/xyz-refund-api`: `POST /refunds` (public, via ingress). It writes `refunds`, then calls
  `def-payment-api` `POST /payments` with a negative amount.
- Repo `acme/def-payment-api`: `POST /payments` writes table `payments` on `pay-db`. There is no ingress or gateway
  route; only the two services call it.

The repos were scanned in the order DEF, ABC, XYZ.
