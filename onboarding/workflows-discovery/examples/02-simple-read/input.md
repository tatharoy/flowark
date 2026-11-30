# Example 02: a simple read is still a workflow

Same product and gateway as example 01. Gateway route `Path=/api/orders/**` with `StripPrefix=1`.

`OrderController.java`
```java
@GetMapping("/orders/{id}") @Operation(summary = "Get Order")
public OrderDto get(@PathVariable UUID id) { return repository.findById(id).map(mapper::toDto).orElseThrow(NotFound::new); }
```
`@ExceptionHandler(NotFound.class)` returns 404.
