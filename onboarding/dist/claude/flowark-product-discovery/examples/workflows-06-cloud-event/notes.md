# Why this output

- **An event entry (20).** The SAM `S3` event source is the trigger: type `event`, with the event name and bucket
  as the endpoint.
- **DynamoDB is a database (50).** A `get_item` is `database_read`, labelled with the table. The SNS publish is
  `sns`, async, labelled with the topic.
