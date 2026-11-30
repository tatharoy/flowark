# Example 04: a consumer of a topic another product produces is an entry point

Product **Fulfilment**. The topic `customer.address-changed` is produced by Customer 360 (another product) on the
shared `Kafka ful-msk` cluster. No Fulfilment repo produces it.

`ful-shipping-worker`
```java
@KafkaListener(topics = "customer.address-changed", groupId = "shipping-address")
void onAddressChanged(AddressChanged e) {
  shipments.updateAddressForOpenShipments(e.customerId(), e.address());   // UPDATE shipping.shipment ... (ful-pg)
  redis.delete("customer-address:" + e.customerId());                      // RedisTemplate on ful-cache
}
```
