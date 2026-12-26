# Example 04: Python Lambda (AWS SAM) with SQS, SNS, DynamoDB and S3

## Setup answers

- Product **Notifications**, GitHub organization `acme`, scope rule `ntf-*`
- Flowark environments `dev`, `prod`. The repos spell them `dev` and `prod`.
- Flowark tools: `CloudWatch` (logging)
- Existing Flowark platforms: `AWS RDS eu-west-1` and `AWS S3 eu-west-1`, created when Orders was onboarded
- Accounts: dev `111111111111`, prod `222222222222`

## Repo `acme/ntf-notifier` (class `app`)

`template.yaml` (excerpt)
```yaml
Transform: AWS::Serverless-2016-10-31
Parameters:
  Env: { Type: String, AllowedValues: [dev, prod] }
Resources:
  NotifierFunction:
    Type: AWS::Serverless::Function
    Properties:
      FunctionName: !Sub ntf-notifier-${Env}
      Runtime: python3.12
      Handler: app.handler
      Environment:
        Variables:
          POWERTOOLS_SERVICE_NAME: ntf-notifier
          PREFS_TABLE: !Ref PreferencesTable
          TEMPLATE_BUCKET: !Sub ntf-templates-${Env}
          SENT_TOPIC_ARN: !Ref SentTopic
      Events:
        Requests:
          Type: SQS
          Properties: { Queue: !GetAtt RequestQueue.Arn }
  RequestQueue: { Type: AWS::SQS::Queue, Properties: { QueueName: !Sub ntf-requests-${Env} } }
  SentTopic:    { Type: AWS::SNS::Topic, Properties: { TopicName: !Sub ntf-sent-${Env} } }
  PreferencesTable:
    Type: AWS::DynamoDB::Table
    Properties: { TableName: !Sub ntf-preferences-${Env} }
```

`samconfig.toml`: `[dev.deploy.parameters] region = "eu-west-1"`, `parameter_overrides = "Env=dev"`, and the same for `prod`.

`app.py` (excerpt)
```python
from aws_lambda_powertools import Logger
logger = Logger()
@logger.inject_lambda_context(correlation_id_path="messageAttributes.correlationId.stringValue")
def handler(event, context):
    prefs = dynamodb.Table(os.environ["PREFS_TABLE"]).get_item(...)
    body = s3.get_object(Bucket=os.environ["TEMPLATE_BUCKET"], Key=f"templates/{kind}.html")
    sns.publish(TopicArn=os.environ["SENT_TOPIC_ARN"], ...)
```

`requirements.txt`: `aws-lambda-powertools==2.38.0`, `boto3`

`CODEOWNERS`: `* @acme/notifications-team`
