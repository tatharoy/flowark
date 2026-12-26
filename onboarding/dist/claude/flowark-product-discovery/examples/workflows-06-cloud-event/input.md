# Example 06: a Lambda started by an S3 event

`template.yaml`
```yaml
NotifierFunction:
  Events:
    Upload: { Type: S3, Properties: { Bucket: !Ref UploadBucket, Events: s3:ObjectCreated:* } }   # bucket ntf-uploads
```
`app.py`: reads `ntf-preferences` (DynamoDB `get_item`), then `sns.publish(TopicArn=SENT_TOPIC_ARN)` (`ntf-sent`).
