resource "aws_sns_topic" "alerts" {
  name = "loomai-staging-control-alerts"
  lifecycle {
    prevent_destroy = true
  }
}

locals {
  publishers = {
    "events.rds.amazonaws.com" = "arn:aws:rds:eu-north-1:${var.account_id}:db:loomai-staging-control"
    "cloudwatch.amazonaws.com" = "arn:aws:cloudwatch:eu-north-1:${var.account_id}:alarm:loomai-staging-control-*"
    "budgets.amazonaws.com"    = "arn:aws:budgets::${var.account_id}:budget/loomai-staging-control"
  }
}

# Subscribe the reviewed recipient separately; do not put mailboxes in state.
resource "aws_sns_topic_policy" "alerts" {
  arn = aws_sns_topic.alerts.arn
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [for service, source in local.publishers : {
      Sid       = "PublishFrom${replace(service, ".", "")}"
      Effect    = "Allow"
      Principal = { Service = service }
      Action    = "sns:Publish"
      Resource  = aws_sns_topic.alerts.arn
      Condition = {
        StringEquals = { "aws:SourceAccount" = var.account_id }
        ArnLike      = { "aws:SourceArn" = source }
      }
    }]
  })
}
