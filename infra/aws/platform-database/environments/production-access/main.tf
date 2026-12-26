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
    key          = "platform-database/production-access/terraform.tfstate"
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

variable "gateway" {
  type = object({
    ami_id      = string
    client_ipv4 = string
    public_key  = string
  })
  default = null
}

module "access" {
  source  = "../../modules/production-access"
  gateway = var.gateway
}

output "network" { value = module.access.network }
output "gateway" { value = module.access.gateway }
