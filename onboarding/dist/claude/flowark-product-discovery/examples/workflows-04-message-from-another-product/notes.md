# Why this output

- **A message entry (20).** The listener is the entry: type `message`, endpoint the topic, no method.
- **Edge, because the producer is outside (70).** No product repo produces the topic; Customer 360 does. So the
  entry is reachable from outside the product and gets its own workflow.
- **The source broker is not drawn.** The entry endpoint already names the topic. The producer is another product,
  and its side of the flow is not traced.
- **Protocols (50).** The `UPDATE` is `database_write`. The cache delete is `cache_write`, labelled with the key
  pattern. The name comes from the listener method (`onAddressChanged`), restated as a business action.
