# Why this output

- **An MDB is a message entry (20).** The `destination` activation property is the queue it consumes.
- **SOAP (50).** The JAX-WS port call is `soap`, labelled with the operation, to the external partner, and the
  flow stops there. `toRequest` maps `txnId` to `settlementRef`, which gives a `correlationMapping` (60).
- **The reply queue.** It is an `ibm_mq` async call to the queue manager system.
