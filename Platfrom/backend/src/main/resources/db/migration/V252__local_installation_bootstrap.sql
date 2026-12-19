create table platform_local_installation (
    id varchar(64) primary key,
    initialized boolean not null default false,
    initialized_at timestamp with time zone,
    admin_user_id varchar(64),
    owner_user_id varchar(64),
    customer_id varchar(64)
);

insert into platform_local_installation (id, initialized) values ('local', false);
