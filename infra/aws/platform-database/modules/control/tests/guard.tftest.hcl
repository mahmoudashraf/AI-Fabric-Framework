mock_provider "aws" {
  mock_data "aws_availability_zones" {
    defaults = { names = ["eu-north-1a", "eu-north-1b"] }
  }
}

variables {
  account_id             = "000000000000"
  environment            = "staging"
  engine_version         = "18.6"
  notification_topic_arn = "arn:aws:sns:eu-north-1:000000000000:unit"
  network = {
    source_ips    = ["192.0.2.21"]
    staging_pilot = true
  }
}

run "restricted_pilot" {
  command = plan
  assert {
    condition = (
      aws_db_instance.control.deletion_protection &&
      aws_db_instance.control.storage_encrypted &&
      one(aws_db_parameter_group.postgres.parameter).value == "1" &&
      contains(one(aws_s3_bucket_server_side_encryption_configuration.archive.rule).blocked_encryption_types, "SSE-C") &&
      aws_db_instance.control.manage_master_user_password &&
      aws_db_instance.control.backup_retention_period == 7 &&
      aws_db_instance.control.allocated_storage == 20 &&
      aws_s3_bucket.archive.bucket == "loomai-staging-control-000000000000-eu-north-1" &&
      one(aws_budgets_budget.control.cost_filter).name == "Region" &&
      length(aws_vpc_security_group_ingress_rule.postgres) == 1 &&
      aws_vpc_security_group_ingress_rule.postgres["192.0.2.21"].cidr_ipv4 == "192.0.2.21/32"
    )
    error_message = "Staging storage, secrets, access or backup policy changed."
  }
}

run "deny_public_production" {
  command = plan
  variables {
    environment            = "production"
    notification_topic_arn = "arn:aws:sns:eu-central-1:000000000000:unit"
  }
  expect_failures = [aws_db_subnet_group.database]
}

run "reject_staging_single_zone_override" {
  command = plan
  variables { production_single_az = true }
  expect_failures = [var.production_single_az]
}

run "private_single_zone_production" {
  command = plan
  variables {
    environment            = "production"
    production_single_az   = true
    notification_topic_arn = "arn:aws:sns:eu-central-1:000000000000:unit"
    network = {
      vpc_id     = "vpc-0123456789abcdef0"
      subnet_ids = ["subnet-aaaaaaaaaaaaaaaaa", "subnet-bbbbbbbbbbbbbbbbb"]
      source_ips = ["10.90.0.10"]
    }
  }
  override_data {
    target = data.aws_subnet.private["subnet-aaaaaaaaaaaaaaaaa"]
    values = { vpc_id = "vpc-0123456789abcdef0", availability_zone = "eu-central-1a", map_public_ip_on_launch = false }
  }
  override_data {
    target = data.aws_subnet.private["subnet-bbbbbbbbbbbbbbbbb"]
    values = { vpc_id = "vpc-0123456789abcdef0", availability_zone = "eu-central-1b", map_public_ip_on_launch = false }
  }
  assert {
    condition = (
      !aws_db_instance.control.multi_az &&
      !aws_db_instance.control.publicly_accessible &&
      aws_db_instance.control.instance_class == "db.t4g.small" &&
      aws_db_instance.control.backup_retention_period == 35 &&
      aws_db_instance.control.deletion_protection &&
      aws_db_instance.control.storage_encrypted &&
      one(aws_db_parameter_group.postgres.parameter).value == "1" &&
      one(one(aws_s3_bucket_object_lock_configuration.archive.rule).default_retention).days == 35 &&
      aws_budgets_budget.control.limit_amount == "40" &&
      length(aws_vpc_security_group_ingress_rule.postgres) == 1 &&
      aws_vpc_security_group_ingress_rule.postgres["10.90.0.10"].cidr_ipv4 == "10.90.0.10/32"
    )
    error_message = "A no-standby pilot must retain production protections."
  }
}

run "empty_staging_pilot" {
  command = plan
  variables { empty_pilot = true }
  assert {
    condition = (
      aws_db_instance.control.backup_retention_period == 1 &&
      aws_db_instance.control.tags.DataUse == "empty-pilot-only" &&
      aws_db_instance.control.deletion_protection &&
      one(one(aws_s3_bucket_object_lock_configuration.archive.rule).default_retention).days == 7
    )
    error_message = "The rehearsal exception must not reduce archive retention or disable backups."
  }
}

run "deny_short_retention_elsewhere" {
  command = plan
  variables {
    environment            = "production"
    notification_topic_arn = "arn:aws:sns:eu-central-1:000000000000:unit"
    empty_pilot            = true
  }
  expect_failures = [var.empty_pilot, aws_db_subnet_group.database]
}

run "archived_staging" {
  command = plan
  variables { archived_staging = true }
  assert {
    condition = (
      aws_db_instance.control.backup_retention_period == 1 &&
      aws_db_instance.control.tags.DataUse == "staging-nightly-archive" &&
      one(one(aws_s3_bucket_object_lock_configuration.archive.rule).default_retention).days == 7
    )
    error_message = "Staging must retain independent archives."
  }
}

run "reject_ambiguous_mode" {
  command = plan
  variables {
    archived_staging = true
    empty_pilot      = true
  }
  expect_failures = [var.archived_staging]
}

run "no_production_archive_exception" {
  command = plan
  variables {
    environment            = "production"
    notification_topic_arn = "arn:aws:sns:eu-central-1:000000000000:unit"
    archived_staging       = true
  }
  expect_failures = [var.archived_staging, aws_db_subnet_group.database]
}

run "deny_cidr" {
  command = plan
  variables {
    network = { source_ips = ["0.0.0.0/0"], staging_pilot = true }
  }
  expect_failures = [var.network]
}

run "deny_downgrade" {
  command = plan
  variables { engine_version = "17.9" }
  expect_failures = [var.engine_version]
}

run "deny_wrong_alert_region" {
  command = plan
  variables { notification_topic_arn = "arn:aws:sns:eu-central-1:000000000000:unit" }
  expect_failures = [var.notification_topic_arn]
}

run "deny_cross_account_alerts" {
  command = plan
  variables { notification_topic_arn = "arn:aws:sns:eu-north-1:111111111111:unit" }
  expect_failures = [var.notification_topic_arn]
}
