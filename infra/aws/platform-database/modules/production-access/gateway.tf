# First provision only the private network. Enable the gateway only after the
# independent production root has created the empty, protected RDS instance.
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
  validation {
    condition = var.gateway == null ? true : (
      can(regex("^ami-[0-9a-f]{17}$", var.gateway.ami_id)) &&
      contains(["a", "b"], var.gateway.slot) &&
      (var.gateway.replacement == null ? true : (
        var.gateway.replacement.client_ipv4 != var.gateway.client_ipv4 &&
        var.gateway.replacement.public_key != var.gateway.public_key &&
        can(regex("^ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAI[A-Za-z0-9+/]{43}$", var.gateway.replacement.public_key)) &&
        can(cidrnetmask("${var.gateway.replacement.client_ipv4}/32")) &&
        !can(regex("^(0|10|127|169\\.254|172\\.(1[6-9]|2[0-9]|3[01])|192\\.168|22[4-9]|2[3-5][0-9])\\.", var.gateway.replacement.client_ipv4))
      )) &&
      can(regex("^ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAI[A-Za-z0-9+/]{43}$", var.gateway.public_key)) &&
      can(cidrnetmask("${var.gateway.client_ipv4}/32")) &&
      !can(regex("^(0|10|127|169\\.254|172\\.(1[6-9]|2[0-9]|3[01])|192\\.168|22[4-9]|2[3-5][0-9])\\.", var.gateway.client_ipv4))
    )
    error_message = "Use the pinned AMI, one production egress IPv4 and a dedicated Ed25519 public key without options or comment."
  }
}

locals {
  enabled = var.gateway == null ? 0 : 1
  # Keep resource identities stable when the replacement becomes the sole client.
  alternate = try(var.gateway.slot, "a") == "a" ? "b" : "a"
  clients = var.gateway == null ? {} : merge({
    (var.gateway.slot) = { client_ipv4 = var.gateway.client_ipv4, public_key = var.gateway.public_key }
  }, var.gateway.replacement == null ? {} : { (local.alternate) = var.gateway.replacement })
}

moved {
  from = aws_security_group.access[0]
  to   = aws_security_group.access["a"]
}
moved {
  from = aws_instance.access[0]
  to   = aws_instance.access["a"]
}
moved {
  from = aws_eip.access[0]
  to   = aws_eip.access["a"]
}

data "aws_ami" "gateway" {
  count  = local.enabled
  owners = ["amazon"]
  filter {
    name   = "image-id"
    values = [var.gateway.ami_id]
  }
  filter {
    name   = "name"
    values = ["al2023-ami-2023.*-kernel-*-arm64"]
  }
  filter {
    name   = "architecture"
    values = ["arm64"]
  }
}

data "aws_db_instance" "control" {
  count                  = local.enabled
  db_instance_identifier = local.name
  lifecycle {
    postcondition {
      condition = (
        self.engine == "postgres" && self.db_instance_class == (var.stockholm_free ? "db.t4g.micro" : "db.t4g.small") &&
        self.port == 5432 && self.storage_encrypted && self.backup_retention_period == (var.stockholm_free ? 1 : 35) &&
        !self.publicly_accessible && !self.multi_az && self.db_subnet_group == local.name &&
        length(self.vpc_security_groups) == 1 &&
        can(regex("^loomai-production-control[.][a-z0-9]+[.]${var.stockholm_free ? "eu-north-1" : "eu-central-1"}[.]rds[.]amazonaws[.]com$", self.address))
      )
      error_message = "Stop: unexpected production database, endpoint, protection or standby settings."
    }
  }
}

data "aws_db_subnet_group" "control" {
  count = local.enabled
  name  = local.name
}

resource "aws_subnet" "gateway" {
  count                   = local.enabled
  vpc_id                  = aws_vpc.control.id
  cidr_block              = cidrsubnet(aws_vpc.control.cidr_block, 2, 0)
  availability_zone       = data.aws_db_instance.control[0].availability_zone
  map_public_ip_on_launch = false
  lifecycle {
    precondition {
      condition = (
        data.aws_db_subnet_group.control[0].vpc_id == aws_vpc.control.id &&
        toset(data.aws_db_subnet_group.control[0].subnet_ids) == toset(aws_subnet.database[*].id)
      )
      error_message = "The database must use exactly the two private subnets in this VPC."
    }
    # A manually recovered database may move zones; do not replace a
    # working gateway simply because it no longer shares the database AZ.
    ignore_changes = [availability_zone]
  }
}

resource "aws_internet_gateway" "access" {
  count  = local.enabled
  vpc_id = aws_vpc.control.id
}

resource "aws_route_table" "access" {
  count  = local.enabled
  vpc_id = aws_vpc.control.id
  route {
    cidr_block = "0.0.0.0/0"
    gateway_id = aws_internet_gateway.access[0].id
  }
}

resource "aws_route_table_association" "access" {
  count          = local.enabled
  subnet_id      = aws_subnet.gateway[0].id
  route_table_id = aws_route_table.access[0].id
}

resource "aws_security_group" "access" {
  for_each = local.clients
  name     = each.key == "a" ? "${local.name}-access" : "${local.name}-access-b"
  vpc_id   = aws_vpc.control.id
  ingress {
    from_port   = 2222
    to_port     = 2222
    protocol    = "tcp"
    cidr_blocks = ["${each.value.client_ipv4}/32"]
  }
  egress {
    from_port       = 5432
    to_port         = 5432
    protocol        = "tcp"
    security_groups = data.aws_db_instance.control[0].vpc_security_groups
  }
}

resource "aws_instance" "access" {
  for_each                    = local.clients
  ami                         = data.aws_ami.gateway[0].id
  instance_type               = var.stockholm_free ? "t4g.micro" : "t4g.nano"
  subnet_id                   = aws_subnet.gateway[0].id
  private_ip                  = local.gateway_ips[each.key]
  associate_public_ip_address = false
  vpc_security_group_ids      = [aws_security_group.access[each.key].id]
  user_data_replace_on_change = true
  user_data = templatefile("${path.module}/forward.sh.tftpl", {
    endpoint    = data.aws_db_instance.control[0].address
    client_ipv4 = each.value.client_ipv4
    public_key  = each.value.public_key
  })
  credit_specification { cpu_credits = "standard" }
  metadata_options {
    http_tokens                 = "required"
    http_put_response_hop_limit = 1
  }
  root_block_device {
    volume_size = 8
    volume_type = "gp3"
    encrypted   = true
  }
  lifecycle {
    # EC2 reports this flag as true after the separately managed EIP
    # attaches. Replacing the instance would drop the tunnel and its pin.
    ignore_changes = [associate_public_ip_address]
  }
  tags = { Name = aws_security_group.access[each.key].name }
}

resource "aws_eip" "access" {
  for_each   = local.clients
  domain     = "vpc"
  instance   = aws_instance.access[each.key].id
  depends_on = [aws_route_table_association.access]
}

output "gateway" {
  value = var.gateway == null ? null : {
    address     = aws_eip.access[var.gateway.slot].public_ip
    instance_id = aws_instance.access[var.gateway.slot].id
    endpoint    = data.aws_db_instance.control[0].address
  }
}

output "replacement" {
  value = try(var.gateway.replacement, null) == null ? null : {
    address     = aws_eip.access[local.alternate].public_ip
    instance_id = aws_instance.access[local.alternate].id
    endpoint    = data.aws_db_instance.control[0].address
  }
}
