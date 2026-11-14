# Why this output

- **Stack (20).** `AWS::Serverless::Function` with `Runtime: python3.12` is a `function`. The name comes from
  `POWERTOOLS_SERVICE_NAME`, without the environment suffix.
- **Platform (30).** SAM on AWS with region `eu-west-1` from `samconfig.toml` gives a new `serverless` platform
  (`technology: lambda`).
  - Each managed service gets one platform per region, typed by kind: SQS is `message_queue`, SNS is `event_bus`
    and DynamoDB is `key_value_database`.
  - `AWS S3 eu-west-1` already exists in Flowark, so it is referenced by name and not emitted again.
- **One system per physical resource (50).**
  - SQS, SNS, DynamoDB and S3 are each **one system per account and region**, whatever the queue, topic, table or
    bucket.
  - The dev and prod accounts differ, but each pair is the same product resource in two environments, so it is one
    system. `endpoints` records the account per environment.
  - Four technologies make four systems. The queue, topic, table and bucket names are workflow details. `{env}` in
    `resources-used.json` stands for the environment suffix.
- **Attributes (60).**
  - The CloudWatch log group follows the fixed Lambda pattern `/aws/lambda/<FunctionName>`. The function name
    differs by environment, so so does the log group, and the fields are scoped.
  - Powertools writes `service` into every log line, so it is a real log field.
  - `identifierField` is `correlation_id`, the key Powertools writes when `correlation_id_path` is set.
- **Version.** There is no version in the repo, so `version` is left out.
