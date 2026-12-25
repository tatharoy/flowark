# Example 05: a scheduled batch job

Repo `acme/pay-settlement-job` (Spring Batch):

`chart/templates/cronjob.yaml`
```yaml
kind: CronJob
spec: { schedule: "0 2 * * *" }
```
`SettlementJobConfig.java`
- reader: `JdbcCursorItemReader` on `SELECT ... FROM payments WHERE settled = false` (pay-db)
- writer 1: `S3Client.putObject(bucket "pay-reports", key "settlement/{date}.csv")`
- writer 2: `sftp.put(file, "/outbound/settlement/{date}.csv")` to `sftp.bank.example.com` (the `Bank SFTP` system, external)
- writer 3: `UPDATE payments SET settled = true`
