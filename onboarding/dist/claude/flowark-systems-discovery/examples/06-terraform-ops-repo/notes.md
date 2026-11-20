# Why this output

- **Infra repos come first (10).** This repo creates no application. It confirms and enriches resources that
  applications reference.
- **Merge, not duplicate (50).**
  - The Route 53 record `orders-db.<env>.acme.internal` points to `aws_db_instance.orders`. That is the same
    endpoint as `PostgreSQL orders-db` from batch 1, so the existing system is updated: the engine version is added
    and the platform team becomes the owner, because it creates the resource. Its name stays the same.
  - `aws_msk_cluster` `ord-msk-<env>` matches the broker host names in `Kafka ord-msk`, which is updated the same way.
- **New resource.** `aws_s3_bucket` `ord-exports-<env>` is the first S3 use in these Orders accounts.
  - It creates the system `S3 ord (eu-west-1)`, one per account and region, and the platform `AWS S3 eu-west-1`
    (`object_storage`), which did not exist yet. The bucket name would go in
    `resources-used.json` once an application is known to use it.
  - No confirmed repo uses it, so `needsReview: true` is set and the open question stays in the report.
- **Never copied.** `random_password`, the instance sizes and the tags are not output. `metadata.awsResource` keeps
  the Terraform address for traceability. `{env}` stands for the environment suffix.
- **Output.** These three items replace the earlier versions in the checkpoint. On upload, **merge** mode updates
  the two existing systems and adds the S3 system.
