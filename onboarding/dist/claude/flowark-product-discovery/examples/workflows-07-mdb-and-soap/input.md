# Example 07: a WebLogic message-driven bean that calls a partner over SOAP

`SettlementMDB.java`
```java
@MessageDriven(activationConfig = @ActivationConfigProperty(propertyName = "destination", propertyValue = "PAY.SETTLE.IN"))
public void onMessage(Message m) {
  Settlement s = dao.insert(parse(m));                              // INSERT PAY.SETTLEMENT (jdbc/PayDS)
  ClearingResult r = clearingPort.submitClearing(toRequest(s));     // JAX-WS client, wsdl clearinghouse.example.com
  sender.send("PAY.SETTLE.OUT", result(s, r));                      // JMS on QM_PAY01
}
```
`PAY.SETTLE.IN` is fed by the mainframe (outside the product).
