variable "production_single_az" {
  type    = bool
  default = false
  validation {
    condition     = !var.production_single_az || (var.environment == "production" && !var.network.staging_pilot)
    error_message = "A production single-zone pilot requires private connectivity and production retention."
  }
}

variable "empty_pilot" {
  type    = bool
  default = false
  validation {
    condition     = !var.empty_pilot || (var.environment == "staging" && var.network.staging_pilot)
    error_message = "Short retention is allowed only for the empty, restricted staging pilot."
  }
}

variable "archived_staging" {
  type    = bool
  default = false
  validation {
    condition     = !var.archived_staging || (!var.empty_pilot && var.environment == "staging" && var.network.staging_pilot)
    error_message = "The one-day plus seven-day archive exception is only for approved one.com staging."
  }
}

variable "engine_version" {
  type = string
  validation {
    condition     = can(regex("^18\\.([6-9]|[1-9][0-9]+)(-R[0-9]+)?$", var.engine_version))
    error_message = "Use an orderable, reviewed PostgreSQL 18 minor no older than 18.6."
  }
}

locals {
  production = var.environment == "production"
}

resource "aws_db_parameter_group" "postgres" {
  name   = local.name
  family = "postgres18"
  parameter {
    name         = "rds.force_ssl"
    value        = "1"
    apply_method = "pending-reboot"
  }
}

resource "aws_db_instance" "control" {
  identifier                      = local.name
  engine                          = "postgres"
  engine_version                  = var.engine_version
  instance_class                  = local.production ? "db.t4g.small" : "db.t4g.micro"
  multi_az                        = local.production && !var.production_single_az
  username                        = "loomai_dba"
  manage_master_user_password     = true
  parameter_group_name            = aws_db_parameter_group.postgres.name
  db_subnet_group_name            = aws_db_subnet_group.database.name
  vpc_security_group_ids          = [aws_security_group.postgres.id]
  publicly_accessible             = local.pilot
  port                            = 5432
  allocated_storage               = 20
  storage_type                    = "gp3"
  storage_encrypted               = true
  backup_retention_period         = local.production ? 35 : (var.empty_pilot || var.archived_staging ? 1 : 7)
  tags                            = var.empty_pilot ? { DataUse = "empty-pilot-only" } : (var.archived_staging ? { DataUse = "staging-nightly-archive" } : {})
  backup_window                   = "02:00-03:00"
  maintenance_window              = "sun:04:00-sun:05:00"
  deletion_protection             = true
  skip_final_snapshot             = false
  final_snapshot_identifier       = "${local.name}-retained-final"
  delete_automated_backups        = false
  copy_tags_to_snapshot           = true
  auto_minor_version_upgrade      = false
  allow_major_version_upgrade     = false
  apply_immediately               = false
  enabled_cloudwatch_logs_exports = []
  depends_on                      = [aws_route_table_association.pilot]

  lifecycle {
    prevent_destroy = true
  }
}

# Secret values are populated by the service owner outside Terraform.
resource "aws_secretsmanager_secret" "runtime" {
  for_each                = toset(["platform", "operations"])
  name                    = "loomai/${var.environment}/control/${each.key}"
  recovery_window_in_days = 30
  lifecycle {
    prevent_destroy = true
  }
}

output "connection" {
  value = {
    endpoint        = aws_db_instance.control.address
    port            = aws_db_instance.control.port
    environment     = var.environment
    operator_secret = aws_db_instance.control.master_user_secret[0].secret_arn
    service_secrets = { for k, v in aws_secretsmanager_secret.runtime : k => v.arn }
    archive         = aws_s3_bucket.archive.id
    tls             = "verify-full"
  }
}
