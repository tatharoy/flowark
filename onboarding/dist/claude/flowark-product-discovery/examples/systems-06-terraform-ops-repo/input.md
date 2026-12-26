# Example 06: a Terraform ops repo that confirms and enriches existing systems

This is batch 2 of the Orders product from example 01. The checkpoint already holds the platforms
`AWS EKS cluster`, `AWS MSK eu-west-1` and `AWS RDS eu-west-1`, and the systems `order-api`,
`PostgreSQL orders-db` and `Kafka ord-msk`.

## Repo `acme/ord-platform-tf` (class `infra`)

`modules/data/main.tf` (excerpt)
```hcl
resource "aws_db_instance" "orders" {
  identifier     = "orders-db-${var.env}"
  engine         = "postgres"
  engine_version = "15.6"
  instance_class = var.env == "prd" ? "db.r6g.xlarge" : "db.t4g.medium"
  password       = random_password.orders.result
  tags           = { product = "orders" }
}

resource "aws_route53_record" "orders_db" {
  name    = "orders-db.${var.env}.acme.internal"
  type    = "CNAME"
  records = [aws_db_instance.orders.address]
}

resource "aws_msk_cluster" "orders" {
  cluster_name           = "ord-msk-${var.env}"
  kafka_version          = "3.6.0"
  number_of_broker_nodes = 2
}

resource "aws_s3_bucket" "exports" {
  bucket = "ord-exports-${var.env}"
  tags   = { product = "orders" }
}
```

`envs/dev/terraform.tfvars`: `env = "dev"`, `region = "eu-west-1"`, account `333333333333`
`envs/prd/terraform.tfvars`: `env = "prd"`, `region = "eu-west-1"`, account `444444444444`

`CODEOWNERS`: `* @acme/orders-platform`

## Questions asked and answers

1. `ord-exports-*` is created here, but no scanned app reads or writes it. Should it be kept? Keep it and mark it
   for review. The reporting team's repo is outside this product.
