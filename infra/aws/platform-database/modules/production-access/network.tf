terraform {
  required_version = ">= 1.10, < 2.0"
  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "= 6.26.0"
    }
  }
}

variable "stockholm_free" {
  type    = bool
  default = false
}

locals {
  name        = "loomai-production-control"
  gateway_ips = { a = "10.219.41.10", b = "10.219.41.11" }
}

data "aws_availability_zones" "region" {
  state = "available"
  filter {
    name   = "zone-type"
    values = ["availability-zone"]
  }
}

resource "aws_vpc" "control" {
  cidr_block           = "10.219.41.0/24"
  enable_dns_hostnames = true
  enable_dns_support   = true
  tags                 = { Name = local.name }
  lifecycle { prevent_destroy = true }
}

# No public addresses or default route on either database subnet.
resource "aws_subnet" "database" {
  count                   = 2
  vpc_id                  = aws_vpc.control.id
  cidr_block              = cidrsubnet(aws_vpc.control.cidr_block, 2, count.index + 1)
  availability_zone       = data.aws_availability_zones.region.names[count.index]
  map_public_ip_on_launch = false
  lifecycle { prevent_destroy = true }
}

resource "aws_route_table" "private" {
  vpc_id = aws_vpc.control.id
  route  = []
}

resource "aws_route_table_association" "private" {
  count          = 2
  subnet_id      = aws_subnet.database[count.index].id
  route_table_id = aws_route_table.private.id
}

# Pass this reviewed, non-secret object to the existing production database
# root. No cross-role access to another root's state or secrets is required.
output "network" {
  value = {
    vpc_id     = aws_vpc.control.id
    subnet_ids = aws_subnet.database[*].id
    source_ips = var.gateway == null ? [local.gateway_ips.a] : [for slot in keys(local.clients) : local.gateway_ips[slot]]
  }
  depends_on = [aws_route_table_association.private]
}
