terraform {
  required_version = ">= 1.10, < 2.0"
  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "= 6.26.0"
    }
  }
  backend "s3" {
    region       = "eu-north-1"
    key          = "platform-database/production-stockholm/terraform.tfstate"
    encrypt      = true
    use_lockfile = true
  }
}

variable "account_id" {
  type = string
  validation {
    condition     = var.account_id == "123456789012"
    error_message = "Pin the reviewed AWS account ID."
  }
}

provider "aws" {
  region              = "eu-north-1"
  allowed_account_ids = [var.account_id]
  default_tags {
    tags = {
      Service      = "loomai-control"
      BillingGroup = "loomai-production-control"
      Environment  = "production"
      ManagedBy    = "terraform"
    }
  }
}

variable "gateway" {
  type = object({
    ami_id      = string
    client_ipv4 = string
    public_key  = string
    slot        = optional(string, "a")
    replacement = optional(object({
      client_ipv4 = string
      public_key  = string
    }))
  })
  default = null
}

module "access" {
  source         = "../../modules/production-access"
  gateway        = var.gateway
  stockholm_free = true
}

output "network" { value = module.access.network }
output "gateway" { value = module.access.gateway }
output "replacement" { value = module.access.replacement }

# Keep this root separate from the paid Frankfurt profile and from staging.
locals {
  name = "loomai-production-control"
}

resource "aws_db_subnet_group" "database" {
  name       = local.name
  subnet_ids = module.access.network.subnet_ids
}

resource "aws_security_group" "database" {
  name   = local.name
  vpc_id = module.access.network.vpc_id
  ingress {
    from_port   = 5432
    to_port     = 5432
    protocol    = "tcp"
    cidr_blocks = [for source in module.access.network.source_ips : "${source}/32"]
  }
  egress = []
}

resource "aws_db_parameter_group" "database" {
  name   = local.name
  family = "postgres18"
  parameter {
    name         = "rds.force_ssl"
    value        = "1"
    apply_method = "pending-reboot"
  }
}

resource "aws_db_instance" "database" {
  identifier                  = local.name
  engine                      = "postgres"
  engine_version              = "18.6"
  instance_class              = "db.t4g.micro"
  allocated_storage           = 20
  storage_type                = "gp3"
  storage_encrypted           = true
  multi_az                    = false
  publicly_accessible         = false
  username                    = "loomai_dba"
  manage_master_user_password = true
  port                        = 5432
  db_subnet_group_name        = aws_db_subnet_group.database.name
  parameter_group_name        = aws_db_parameter_group.database.name
  vpc_security_group_ids      = [aws_security_group.database.id]
  backup_retention_period     = 1
  backup_window               = "02:00-03:00"
  maintenance_window          = "sun:04:00-sun:05:00"
  deletion_protection         = true
  skip_final_snapshot         = false
  final_snapshot_identifier   = "${local.name}-stockholm-retained"
  delete_automated_backups    = false
  allow_major_version_upgrade = false
  auto_minor_version_upgrade  = false
  apply_immediately           = false
  tags                        = { Profile = "stockholm-free-production" }
  lifecycle { prevent_destroy = true }
}

output "database" {
  value = {
    endpoint = aws_db_instance.database.address
    zone     = aws_db_instance.database.availability_zone
    class    = aws_db_instance.database.instance_class
  }
}
