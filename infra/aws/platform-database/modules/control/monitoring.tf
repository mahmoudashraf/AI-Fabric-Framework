variable "notification_topic_arn" {
  type = string
  validation {
    condition     = can(regex("^arn:aws:sns:eu-(north|central)-1:[0-9]{12}:[a-zA-Z0-9_-]+$", var.notification_topic_arn)) && startswith(var.notification_topic_arn, "arn:aws:sns:${local.region}:${var.account_id}:")
    error_message = "Use the confirmed same-region, same-account alert topic."
  }
}

locals {
  alarms = {
    FreeStorageSpace    = ["Minimum", "LessThanThreshold", 5 * 1024 * 1024 * 1024]
    FreeableMemory      = ["Minimum", "LessThanThreshold", 128 * 1024 * 1024]
    CPUCreditBalance    = ["Minimum", "LessThanThreshold", 10]
    CPUUtilization      = ["Average", "GreaterThanThreshold", 80]
    DatabaseConnections = ["Maximum", "GreaterThanThreshold", local.production ? 80 : 40]
  }
}

resource "aws_cloudwatch_metric_alarm" "database" {
  for_each            = local.alarms
  alarm_name          = "${local.name}-${each.key}"
  namespace           = "AWS/RDS"
  metric_name         = each.key
  dimensions          = { DBInstanceIdentifier = aws_db_instance.control.identifier }
  statistic           = each.value[0]
  comparison_operator = each.value[1]
  threshold           = tonumber(each.value[2])
  period              = 300
  evaluation_periods  = 3
  treat_missing_data  = "breaching"
  alarm_actions       = [var.notification_topic_arn]
  ok_actions          = [var.notification_topic_arn]
}

resource "aws_db_event_subscription" "database" {
  name             = local.name
  sns_topic        = var.notification_topic_arn
  source_type      = "db-instance"
  source_ids       = [aws_db_instance.control.identifier]
  event_categories = ["availability", "backup", "failure", "failover", "maintenance"]
}

resource "aws_budgets_budget" "control" {
  name         = local.name
  budget_type  = "COST"
  limit_amount = local.production ? (var.production_single_az ? "40" : "106") : (local.pilot ? "20" : "63")
  limit_unit   = "USD"
  time_unit    = "MONTHLY"
  cost_filter {
    # The linked staging account cannot activate cost allocation tags.
    # Include all Stockholm costs so an inactive tag cannot hide charges.
    name   = local.production ? "TagKeyValue" : "Region"
    values = [local.production ? format("user:BillingGroup$%s", local.name) : local.region]
  }
  dynamic "notification" {
    for_each = [80, 100]
    content {
      comparison_operator       = "GREATER_THAN"
      notification_type         = "ACTUAL"
      threshold_type            = "PERCENTAGE"
      threshold                 = notification.value
      subscriber_sns_topic_arns = [var.notification_topic_arn]
    }
  }
}
