terraform {
  required_version = ">= 1.10, < 2.0"
  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "= 6.26.0"
    }
  }
  backend "s3" {
    region       = "eu-central-1"
    key          = "platform-database/production/terraform.tfstate"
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

variable "production_single_az" {
  description = "Explicit no-standby production pilot; never set on an existing standby deployment."
  type        = bool
  default     = false
}

variable "notification_topic_arn" {
  type = string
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
  region              = "eu-central-1"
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

module "control" {
  source                 = "../../modules/control"
  environment            = "production"
  production_single_az   = var.production_single_az
  account_id             = var.account_id
  engine_version         = var.engine_version
  notification_topic_arn = var.notification_topic_arn
  network                = var.network
}

output "connection" {
  value = module.control.connection
}
