mock_provider "aws" {
  override_during = plan
  mock_data "aws_availability_zones" {
    defaults = { names = ["eu-central-1a", "eu-central-1b"] }
  }
  mock_data "aws_ami" {
    defaults = { id = "ami-1234567890abcdef0" }
  }
  mock_data "aws_db_instance" {
    defaults = {
      address                 = "loomai-production-control.example.eu-central-1.rds.amazonaws.com"
      availability_zone       = "eu-central-1b"
      db_instance_class       = "db.t4g.small"
      engine                  = "postgres"
      port                    = 5432
      vpc_security_groups     = ["sg-1234567890abcdef0"]
      db_subnet_group         = "loomai-production-control"
      publicly_accessible     = false
      multi_az                = false
      storage_encrypted       = true
      backup_retention_period = 35
    }
  }
  mock_data "aws_db_subnet_group" {
    defaults = {
      vpc_id     = "vpc-1234567890abcdef0"
      subnet_ids = ["subnet-1234567890abcdef0", "subnet-1234567890abcdef1"]
    }
  }
}

override_resource {
  target          = aws_vpc.control
  override_during = plan
  values          = { id = "vpc-1234567890abcdef0" }
}
override_resource {
  target          = aws_subnet.database[0]
  override_during = plan
  values          = { id = "subnet-1234567890abcdef0" }
}
override_resource {
  target          = aws_subnet.database[1]
  override_during = plan
  values          = { id = "subnet-1234567890abcdef1" }
}
override_resource {
  target          = aws_subnet.gateway[0]
  override_during = plan
  values          = { id = "subnet-1234567890abcdef2" }
}
variables {
  gateway = {
    ami_id      = "ami-1234567890abcdef0"
    public_key  = "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"
    client_ipv4 = "192.0.2.20"
  }
}

run "network_first" {
  command = plan
  variables { gateway = null }
  assert {
    condition = (
      length(aws_eip.access) == 0 && length(aws_instance.access) == 0 &&
      length(aws_internet_gateway.access) == 0 && length(aws_route_table.private.route) == 0 &&
      length(output.network.subnet_ids) == 2 && one(output.network.source_ips) == "10.219.41.10" &&
      alltrue([for sub in aws_subnet.database : !sub.map_public_ip_on_launch])
    )
    error_message = "The network stage must not create compute, public connectivity or an address."
  }
}

run "dedicated_forwarder" {
  command = plan
  assert {
    condition = (
      length(aws_instance.access) == 1 && length(aws_eip.access) == 1 &&
      aws_instance.access["a"].instance_type == "t4g.nano" &&
      aws_instance.access["a"].private_ip == one(output.network.source_ips) &&
      !aws_instance.access["a"].associate_public_ip_address &&
      aws_instance.access["a"].metadata_options[0].http_tokens == "required" &&
      aws_instance.access["a"].root_block_device[0].encrypted &&
      aws_instance.access["a"].root_block_device[0].volume_size == 8 &&
      aws_instance.access["a"].credit_specification[0].cpu_credits == "standard" &&
      length(aws_route_table.private.route) == 0 &&
      aws_route_table_association.access[0].subnet_id == aws_subnet.gateway[0].id &&
      !contains(output.network.subnet_ids, aws_subnet.gateway[0].id)
    )
    error_message = "Check instance size, encryption, private addresses and subnet separation."
  }
  assert {
    condition = (
      one(aws_security_group.access["a"].ingress).from_port == 2222 &&
      one(aws_security_group.access["a"].ingress).to_port == 2222 &&
      one(one(aws_security_group.access["a"].ingress).cidr_blocks) == "192.0.2.20/32" &&
      one(aws_security_group.access["a"].egress).from_port == 5432 &&
      one(aws_security_group.access["a"].egress).to_port == 5432 &&
      one(one(aws_security_group.access["a"].egress).security_groups) == "sg-1234567890abcdef0"
    )
    error_message = "The gateway must accept one client and reach only the database."
  }
}

run "deny_network_source" {
  command = plan
  variables { gateway = merge(var.gateway, { client_ipv4 = "0.0.0.0/0" }) }
  expect_failures = [var.gateway]
}
run "allow_stockholm_only_as_an_explicit_pilot" {
  command = plan
  variables { stockholm_free = true }
  override_data {
    target = data.aws_db_instance.control[0]
    values = {
      address                 = "loomai-production-control.example.eu-north-1.rds.amazonaws.com"
      availability_zone       = "eu-north-1a"
      db_instance_class       = "db.t4g.micro"
      engine                  = "postgres"
      port                    = 5432
      vpc_security_groups     = ["sg-1234567890abcdef0"]
      db_subnet_group         = "loomai-production-control"
      publicly_accessible     = false
      multi_az                = false
      storage_encrypted       = true
      backup_retention_period = 1
    }
  }
  assert {
    condition     = aws_instance.access["a"].instance_type == "t4g.micro" && aws_instance.access["a"].private_ip == "10.219.41.10"
    error_message = "Free plan requires a supported gateway and the same private source."
  }
}
run "deny_key_options" {
  command = plan
  variables { gateway = merge(var.gateway, { public_key = "invalid key or extra options" }) }
  expect_failures = [var.gateway]
}
run "deny_short_recovery" {
  command = plan
  override_data {
    target = data.aws_db_instance.control[0]
    values = { backup_retention_period = 1 }
  }
  expect_failures = [data.aws_db_instance.control[0]]
}
run "deny_wrong_endpoint" {
  command = plan
  override_data {
    target = data.aws_db_instance.control[0]
    values = { address = "other.example.eu-central-1.rds.amazonaws.com" }
  }
  expect_failures = [data.aws_db_instance.control[0]]
}
run "deny_unreviewed_subnet" {
  command = plan
  override_data {
    target          = data.aws_db_subnet_group.control[0]
    override_during = plan
    values          = { vpc_id = "vpc-1234567890abcdef0", subnet_ids = ["subnet-1234567890abcdef0"] }
  }
  expect_failures = [aws_subnet.gateway[0]]
}

run "temporary_separate_clients" {
  command = plan
  variables {
    gateway = merge(var.gateway, {
      replacement = {
        client_ipv4 = "192.0.2.40"
        public_key  = replace(var.gateway.public_key, "/A$/", "B")
      }
    })
  }
  assert {
    condition = (
      length(aws_eip.access) == 2 &&
      one(one(aws_security_group.access["a"].ingress).cidr_blocks) == "192.0.2.20/32" &&
      one(one(aws_security_group.access["b"].ingress).cidr_blocks) == "192.0.2.40/32" &&
      aws_instance.access["a"].private_ip == "10.219.41.10" &&
      aws_instance.access["b"].private_ip == "10.219.41.11" &&
      length(output.network.source_ips) == 2
    )
    error_message = "Both gateways must be limited to their own client."
  }
}

run "promoted_replacement" {
  command = plan
  variables { gateway = merge(var.gateway, { slot = "b" }) }
  assert {
    condition = (
      length(aws_instance.access) == 1 &&
      one(output.network.source_ips) == "10.219.41.11" &&
      aws_instance.access["b"].private_ip == "10.219.41.11"
    )
    error_message = "The second gateway must retain its address after the switch."
  }
}

run "reject_shared_key" {
  command = plan
  variables {
    gateway = merge(var.gateway, { replacement = { client_ipv4 = "192.0.2.40", public_key = var.gateway.public_key } })
  }
  expect_failures = [var.gateway]
}
