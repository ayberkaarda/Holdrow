-- Halls and their seats. A seat has a name that people read on a ticket, unique in its hall.
create table venue (
    id         uuid primary key default uuidv7(),
    name       text not null check (length(name) between 1 and 200),
    city       text not null check (length(city) between 1 and 200),
    created_at timestamptz not null default now()
);

create table seat (
    venue_id  uuid not null references venue,
    id        text collate "C" not null check (id ~ '^[A-Za-z0-9-]{1,20}$'),
    section   text not null check (length(section) between 1 and 50),
    row_label text not null check (length(row_label) between 1 and 10),
    number    integer not null check (number > 0),
    x         double precision not null,
    y         double precision not null,
    angle     double precision not null,
    primary key (venue_id, id),
    unique (venue_id, section, row_label, number)
);

create table event (
    id                 uuid primary key default uuidv7(),
    venue_id           uuid not null references venue,
    name               text not null check (length(name) between 1 and 200),
    doors_at           timestamptz not null,
    starts_at          timestamptz not null,
    sale_opens_at      timestamptz not null,
    sale_closes_at     timestamptz not null,
    seats_per_customer integer not null check (seats_per_customer between 1 and 20),
    hold_seconds       integer not null check (hold_seconds between 30 and 3600),
    currency           text not null check (currency ~ '^[A-Z]{3}$'),
    created_at         timestamptz not null default now(),
    check (doors_at <= starts_at),
    check (sale_opens_at < sale_closes_at and sale_closes_at <= starts_at),
    unique (id, venue_id)
);
create index event_upcoming on event (starts_at, id);

create table price_category (
    event_id     uuid not null references event,
    name         text not null check (length(name) between 1 and 50),
    position     integer not null,
    amount_minor bigint not null check (amount_minor >= 0),
    primary key (event_id, name)
);

-- Seats that a customer keeps for a limited time.
create table seat_hold (
    id         uuid primary key default uuidv7(),
    event_id   uuid not null references event,
    customer   text not null check (length(customer) between 1 and 200),
    state      text not null default 'ACTIVE' check (state in ('ACTIVE', 'RELEASED', 'EXPIRED')),
    created_at timestamptz not null default now(),
    expires_at timestamptz not null,
    ended_at   timestamptz,
    check (expires_at > created_at),
    check ((state = 'ACTIVE') = (ended_at is null)),
    unique (event_id, id)
);
-- One at a time, so a second request cannot get around the limit of seats per customer.
create unique index seat_hold_one_per_customer on seat_hold (event_id, customer) where state = 'ACTIVE';
create index seat_hold_expiry on seat_hold (expires_at) where state = 'ACTIVE';

-- The stock: exactly one row for each seat that is on sale. It names at most one hold, so no seat can belong to two.
create table event_seat (
    event_id   uuid not null,
    seat_id    text collate "C" not null,
    venue_id   uuid not null,
    category   text not null,
    state      text not null default 'AVAILABLE' check (state in ('AVAILABLE', 'HELD', 'SOLD')),
    hold_id    uuid,
    held_until timestamptz,
    primary key (event_id, seat_id),
    foreign key (event_id, venue_id) references event (id, venue_id),
    foreign key (venue_id, seat_id) references seat,
    foreign key (event_id, category) references price_category,
    foreign key (event_id, hold_id) references seat_hold (event_id, id),
    check ((state = 'AVAILABLE') = (hold_id is null)),
    check ((state = 'HELD') = (held_until is not null))
);
create index event_seat_hold on event_seat (hold_id) where hold_id is not null;
create index event_seat_expiry on event_seat (held_until) where state = 'HELD';

-- Locks and conditions in the service decide who gets a seat. If they have a mistake, this refuses to take the seat away
-- from its owner: a held seat until the end of its hold unless that was given back, and a sold seat for ever.
create function event_seat_keeps_its_owner() returns trigger language plpgsql as $$
begin
    if old.state = 'SOLD' then
        raise exception 'seat % is sold', old.seat_id using errcode = 'restrict_violation';
    end if;
    if old.state = 'HELD' and new.hold_id is distinct from old.hold_id
            and exists (select from seat_hold where id = old.hold_id and state = 'ACTIVE' and expires_at > clock_timestamp()) then
        raise exception 'seat % is held by somebody else', old.seat_id using errcode = 'restrict_violation';
    end if;
    if new.state = 'HELD' and not exists (
            select from seat_hold where id = new.hold_id and state = 'ACTIVE' and expires_at = new.held_until) then
        raise exception 'seat % must be held as long as its hold', new.seat_id using errcode = 'restrict_violation';
    end if;
    return new;
end
$$;
create trigger event_seat_owner before update on event_seat for each row execute function event_seat_keeps_its_owner();

-- What a hold was about, also after it has ended.
create table seat_hold_seat (
    hold_id  uuid not null,
    event_id uuid not null,
    seat_id  text collate "C" not null,
    primary key (hold_id, seat_id),
    foreign key (event_id, hold_id) references seat_hold (event_id, id),
    foreign key (event_id, seat_id) references event_seat
);

grant select, insert on venue, seat, event, price_category, event_seat, seat_hold, seat_hold_seat to ${app_role};
grant update (state, hold_id, held_until) on event_seat to ${app_role};
grant update (state, ended_at) on seat_hold to ${app_role};
