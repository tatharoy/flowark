# Why this output

- **A schedule entry (20).** The `CronJob` schedule is the endpoint, with no method. A schedule is always
  reachable from outside the product, because time starts it.
- **Read and write of the same table (50).** These are two connections, `database_read` and `database_write`, both
  labelled `payments`.
- **Storage and files (50).**
  - The S3 write is `object_storage_write`, labelled with the bucket and prefix.
  - The SFTP upload is `file_write` to the external `Bank SFTP` system. The flow stops there, because the system
    is external.
- **Scheduler.** It goes in `metadata.scheduler`. It is not a system.
