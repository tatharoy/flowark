# Example 09: an outbox relay started by new rows

Repo `acme/ord-outbox-relay`:
```java
@Scheduled(fixedDelay = 500)
void relay() {
  var rows = jdbc.query("SELECT * FROM sales.outbox_events WHERE sent_at IS NULL FOR UPDATE SKIP LOCKED", mapper);
  rows.forEach(r -> kafka.send(r.topic(), r.key(), r.payload()));          // topics orders.events
  jdbc.update("UPDATE sales.outbox_events SET sent_at = now() WHERE id IN (...)");
}
```
