-- The release queue remains the only writer to provider infrastructure.
create table platform_fleet_release (
    digest varchar(64) primary key,
    manifest text not null,
    signature varchar(128) not null,
    registered_by varchar(255) not null,
    registered_at timestamp with time zone not null
);

create table platform_fleet_run (
    id varchar(64) primary key,
    manifest_digest varchar(64) not null references platform_fleet_release(digest),
    scope_hash varchar(64) not null,
    environment varchar(64) not null,
    state varchar(32) not null,
    revision bigint not null,
    created_by varchar(255) not null,
    created_at timestamp with time zone not null,
    approved_by varchar(255),
    approved_at timestamp with time zone,
    updated_at timestamp with time zone not null
);

create table platform_fleet_item (
    id varchar(64) primary key,
    run_id varchar(64) not null references platform_fleet_run(id),
    position_index integer not null,
    deployment_id varchar(128) not null,
    target_id varchar(128) not null,
    source_release varchar(128) not null,
    source_version varchar(128) not null,
    source_artifact varchar(128) not null,
    source_fingerprint varchar(64) not null,
    desired_config varchar(64) not null,
    source_image varchar(80) not null,
    source_framework varchar(80) not null,
    mode varchar(48) not null,
    changed_fields varchar(2048) not null,
    desired_version varchar(128),
    new_release varchar(128),
    rollback_release varchar(128),
    state varchar(32) not null,
    reason varchar(96),
    updated_at timestamp with time zone not null,
    unique(run_id, position_index),
    unique(run_id, deployment_id, target_id)
);
create index platform_fleet_customer_lookup on platform_fleet_item(deployment_id, updated_at);

create table platform_fleet_evidence (
    id varchar(64) primary key,
    run_id varchar(64) not null references platform_fleet_run(id),
    item_id varchar(64) references platform_fleet_item(id),
    revision bigint not null,
    operation_key varchar(128) not null unique,
    command_digest varchar(64) not null,
    evidence_digest varchar(64) not null,
    actor varchar(255) not null,
    phase varchar(32) not null,
    outcome varchar(96) not null,
    elapsed_ms bigint not null,
    free_mib bigint,
    required_mib bigint,
    outage_seconds bigint,
    recorded_at timestamp with time zone not null,
    unique(run_id,revision)
);

-- Claim and the actual apply are in the same database transaction. Do not
-- release an expired claim without reconciling its authoritative release.
create table platform_fleet_claim (
    deployment_id varchar(128) primary key,
    item_id varchar(64) not null unique references platform_fleet_item(id),
    release_id varchar(128) not null unique,
    lease_until timestamp with time zone not null
);

-- One shared deployment at a time per installation. The row exists even before the first claim.
create table platform_fleet_gate (
    slot integer primary key,
    active_run varchar(64) references platform_fleet_run(id)
);
insert into platform_fleet_gate(slot) values (1);
