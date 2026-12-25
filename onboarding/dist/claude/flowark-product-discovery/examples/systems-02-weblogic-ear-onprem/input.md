# Example 02: Java EE application on an on-prem WebLogic domain

## Setup answers

- Product **Payments Legacy**. Bitbucket Data Center project `PAY`, cloned locally because no Bitbucket MCP server
  was available. Scope: the explicit list `pay-settlement-ear`, `pay-batch`.
- Flowark environments `test`, `prod`. The repos spell them `uat` and `prod`.
- Flowark tools: `Splunk` (logging, universal forwarders on the WebLogic hosts)
- Field conventions: Splunk on VMs uses `source`, `sourcetype` and `index`.
- Existing Flowark platforms: none
- Naming: as deployed.

## Repo `PAY/pay-settlement-ear` (class `app`)

`pom.xml`: `<artifactId>pay-settlement</artifactId><version>5.8.0</version><packaging>ear</packaging>`, Java 8.

`src/main/application/META-INF/weblogic-application.xml`
```xml
<weblogic-application>
  <jdbc-connection-pool><data-source-name>PayDS</data-source-name></jdbc-connection-pool>
  <application-param><param-name>webapp.encoding.default</param-name><param-value>UTF-8</param-value></application-param>
</weblogic-application>
```

`deploy/jdbc/PayDS-jdbc.xml`
```xml
<jdbc-data-source>
  <name>PayDS</name>
  <jdbc-driver-params>
    <url>jdbc:oracle:thin:@//${db.scan.host}:1521/PAYSVC</url>
    <properties><property><name>user</name><value>PAY_APP</value></property></properties>
    <password-encrypted>{AES}xxxxxxxx</password-encrypted>
  </jdbc-driver-params>
  <jdbc-data-source-params><jndi-name>jdbc/PayDS</jndi-name></jdbc-data-source-params>
</jdbc-data-source>
```

`deploy/env/uat.properties`
```properties
db.scan.host=paydb-uat-scan.dc1.acme.local
mq.connName=mqpay01-uat.dc1.acme.local(1414)
mq.queueManager=QM_PAY01
wls.admin.url=t3://paywls-admin-uat.dc1.acme.local:7001
```

`deploy/env/prod.properties`
```properties
db.scan.host=paydb-scan.dc1.acme.local
mq.connName=mqpay01.dc1.acme.local(1414)
mq.queueManager=QM_PAY01
wls.admin.url=t3://paywls-admin.dc1.acme.local:7001
```

`src/main/resources/mq.properties`
```properties
queue.settle.in=PAY.SETTLE.IN
queue.settle.out=PAY.SETTLE.OUT
```

`deploy/wlst/deploy.py` (excerpt)
```python
connect(adminUser, adminPassword, props['wls.admin.url'])
deploy('pay-settlement', '/opt/build/pay-settlement.ear', targets='PayCluster')  # domain PAYDOM
```

`src/main/resources/log4j2.xml`: `%d %-5p [%X{txnId}] %c - %m%n`, file
`/u01/domains/PAYDOM/servers/${sys:weblogic.Name}/logs/settlement.log`

`deploy/splunk/inputs.conf`
```ini
[monitor:///u01/domains/PAYDOM/servers/*/logs/settlement.log]
index = pay_legacy
sourcetype = weblogic:app
```

`src/main/java/com/acme/pay/SettlementDao.java`: SQL on the tables `PAY.SETTLEMENT` and `PAY.LEDGER_ENTRY`.

## Repo `PAY/pay-batch` (class `library`)

There is no deploy configuration. It is a jar with helper classes, used by `pay-settlement-ear`. It is excluded.

## Questions asked and answers

1. Are the WebLogic, Oracle and MQ hosts all in data centre DC1? Yes.
2. One platform per kind of service in DC1, or one for all of them? One per kind: the WebLogic domain `PAYDOM`,
   the Oracle databases and the MQ queue managers are three platforms.
