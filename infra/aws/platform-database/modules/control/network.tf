terraform {
  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "= 6.26.0"
    }
  }
}

variable "environment" {
  type = string
  validation {
    condition     = contains(["staging", "production"], var.environment)
    error_message = "Select a single reviewed environment."
  }
}

variable "account_id" {
  type = string
}

variable "network" {
  description = "Use existing private routed subnets by default; the staging exception builds a dedicated VPC."
  type = object({
    vpc_id        = optional(string)
    subnet_ids    = optional(set(string), [])
    source_ips    = set(string)
    staging_pilot = optional(bool, false)
  })
  validation {
    condition = length(var.network.source_ips) > 0 && alltrue([
      for ip in var.network.source_ips : can(cidrnetmask("${ip}/32")) && !startswith(ip, "0.") && !startswith(ip, "127.")
    ])
    error_message = "Specify exact approved IPv4 addresses only, not networks."
  }
  validation {
    condition = var.network.staging_pilot ? (
      var.network.vpc_id == null && length(var.network.subnet_ids) == 0 &&
      length(var.network.source_ips) == 1 && contains(var.network.source_ips, "192.0.2.21")
    ) : var.network.vpc_id != null && length(var.network.subnet_ids) >= 2
    error_message = "Use two existing private subnets, or the exact one.com staging pilot egress address only."
  }
}

locals {
  name   = "loomai-${var.environment}-control"
  region = var.environment == "staging" ? "eu-north-1" : "eu-central-1"
  pilot  = var.environment == "staging" && var.network.staging_pilot
  vpc_id = local.pilot ? aws_vpc.pilot[0].id : var.network.vpc_id
}

data "aws_availability_zones" "region" {
  state = "available"
}

resource "aws_vpc" "pilot" {
  count                = local.pilot ? 1 : 0
  cidr_block           = "10.219.40.0/24"
  enable_dns_hostnames = true
  enable_dns_support   = true
  tags                 = { Name = local.name }
}

resource "aws_internet_gateway" "pilot" {
  count  = local.pilot ? 1 : 0
  vpc_id = local.vpc_id
}

resource "aws_subnet" "pilot" {
  count                   = local.pilot ? 2 : 0
  vpc_id                  = local.vpc_id
  cidr_block              = cidrsubnet(aws_vpc.pilot[0].cidr_block, 1, count.index)
  availability_zone       = data.aws_availability_zones.region.names[count.index]
  map_public_ip_on_launch = false
}

resource "aws_route_table" "pilot" {
  count  = local.pilot ? 1 : 0
  vpc_id = local.vpc_id
  route {
    cidr_block = "0.0.0.0/0"
    gateway_id = aws_internet_gateway.pilot[0].id
  }
}

resource "aws_route_table_association" "pilot" {
  count          = local.pilot ? 2 : 0
  subnet_id      = aws_subnet.pilot[count.index].id
  route_table_id = aws_route_table.pilot[0].id
}

data "aws_subnet" "private" {
  for_each = var.network.subnet_ids
  id       = each.value
}

resource "aws_db_subnet_group" "database" {
  name       = local.name
  subnet_ids = local.pilot ? toset(aws_subnet.pilot[*].id) : var.network.subnet_ids
  lifecycle {
    precondition {
      condition     = !var.network.staging_pilot || var.environment == "staging"
      error_message = "Production requires private connectivity."
    }
    precondition {
      condition = local.pilot || (
        length(toset([for subnet in data.aws_subnet.private : subnet.availability_zone])) >= 2 &&
        alltrue([for subnet in data.aws_subnet.private : subnet.vpc_id == var.network.vpc_id && !subnet.map_public_ip_on_launch])
      )
      error_message = "Use non-public subnets in two zones in the approved VPC."
    }
  }
}

resource "aws_security_group" "postgres" {
  name        = local.name
  description = "LoomAI control database only"
  vpc_id      = local.vpc_id
}

resource "aws_vpc_security_group_ingress_rule" "postgres" {
  for_each          = var.network.source_ips
  security_group_id = aws_security_group.postgres.id
  cidr_ipv4         = "${each.value}/32"
  ip_protocol       = "tcp"
  from_port         = 5432
  to_port           = 5432
}
