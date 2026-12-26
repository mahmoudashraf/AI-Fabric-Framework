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
    key          = "platform-database/staging/terraform.tfstate"
    encrypt      = true
    use_lockfile = true
  }
}

variable "account_id" {
  type = string
  validation {
    condition     = can(regex("^[0-9]{12}$", var.account_id))
    error_message = "Pin the reviewed AWS account ID."
  }
}

variable "engine_version" {
  type = string
}

variable "empty_pilot" {
  type        = bool
  default     = false
  description = "Temporary one-day RDS retention for a staging rehearsal without customer data."
}

variable "archived_staging" {
  type        = bool
  default     = false
  description = "One day of automatic recovery with independently verified seven-day nightly logical archives."
}

variable "network" {
  type = object({
    vpc_id        = optional(string)
    subnet_ids    = optional(set(string), [])
    source_ips    = set(string)
    staging_pilot = optional(bool, false)
  })
}

provider "aws" {
  region              = "eu-north-1"
  allowed_account_ids = [var.account_id]
  default_tags {
    tags = {
      Service      = "loomai-control"
      BillingGroup = "loomai-staging-control"
      Environment  = "staging"
      ManagedBy    = "terraform"
    }
  }
}

module "control" {
  source                 = "../../modules/control"
  environment            = "staging"
  account_id             = var.account_id
  engine_version         = var.engine_version
  empty_pilot            = var.empty_pilot
  archived_staging       = var.archived_staging
  notification_topic_arn = aws_sns_topic.alerts.arn
  network                = var.network
  depends_on             = [aws_sns_topic_policy.alerts]
}

output "connection" {
  value = module.control.connection
}
