-- Events with a line in front of the sale. The others have no row here.
create table waiting_room (
    event_id   uuid primary key references event,
    per_minute integer not null check (per_minute between 1 and 100000),
    -- When the next person may go in.
    next_at    timestamptz not null
);

create sequence waiting_place;

-- One place for each customer. Who comes back after leaving gets a new one at the end.
create table waiting (
    event_id    uuid not null references waiting_room,
    customer    text not null check (length(customer) between 1 and 200),
    place       bigint not null default nextval('waiting_place'),
    joined_at   timestamptz not null default now(),
    admitted_at timestamptz,
    left_at     timestamptz,
    primary key (event_id, customer)
);
create index waiting_line on waiting (event_id, place) where admitted_at is null and left_at is null;

grant select, insert on waiting_room, waiting to ${app_role};
grant update (next_at) on waiting_room to ${app_role};
grant update (place, joined_at, admitted_at, left_at) on waiting to ${app_role};
grant usage on sequence waiting_place to ${app_role};
