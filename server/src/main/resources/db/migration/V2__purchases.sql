-- While the customer pays, the hold is PAYING: it still ends at the same time, but the customer can neither release it nor
-- begin another one. COMPLETED means that its seats were sold.
alter table seat_hold drop constraint seat_hold_state_check;
alter table seat_hold add constraint seat_hold_state_check
    check (state in ('ACTIVE', 'PAYING', 'COMPLETED', 'RELEASED', 'EXPIRED'));
alter table seat_hold drop constraint seat_hold_check1;
alter table seat_hold add constraint seat_hold_ended_check check ((state in ('ACTIVE', 'PAYING')) = (ended_at is null));
drop index seat_hold_one_per_customer;
create unique index seat_hold_one_per_customer on seat_hold (event_id, customer) where state in ('ACTIVE', 'PAYING');

-- The state of the saga. Whoever continues an unfinished purchase finds here what to do next, also after a crash.
create table purchase (
    id              uuid primary key default uuidv7(),
    event_id        uuid not null references event,
    hold_id         uuid not null,
    customer        text not null,
    state           text not null default 'PAYING'
        check (state in ('PAYING', 'CANCELLING', 'REFUNDING', 'CONFIRMED', 'FAILED', 'REFUNDED')),
    reason          text check (reason in ('DECLINED', 'TIME_IS_OVER', 'SEATS_ARE_GONE', 'CANCELLED_BY_CUSTOMER')),
    payment_method  text not null check (length(payment_method) between 1 and 200),
    amount_minor    bigint not null check (amount_minor >= 0),
    currency        text not null,
    pay_by          timestamptz not null,
    next_attempt_at timestamptz not null default now(),
    attempts        integer not null default 0,
    created_at      timestamptz not null default now(),
    foreign key (event_id, hold_id) references seat_hold (event_id, id)
);
-- After a refusal the customer may try again with another card, but never two at once. A purchase that only gives money
-- back is not in the way, or money that came after a refusal could not go back while the customer tries again.
create unique index purchase_one_per_hold on purchase (hold_id) where state in ('PAYING', 'CANCELLING', 'CONFIRMED');
create index purchase_due on purchase (next_attempt_at) where state in ('PAYING', 'CANCELLING', 'REFUNDING');
create index purchase_of_customer on purchase (customer, id);

create table purchase_step (
    purchase_id uuid not null references purchase,
    position    integer not null,
    state       text not null,
    reason      text,
    at          timestamptz not null default clock_timestamp(),
    primary key (purchase_id, position)
);

create table ticket (
    id          uuid primary key default gen_random_uuid(),
    purchase_id uuid not null references purchase,
    event_id    uuid not null,
    seat_id     text collate "C" not null,
    state       text not null default 'VALID' check (state in ('VALID', 'VOID')),
    created_at  timestamptz not null default now(),
    foreign key (event_id, seat_id) references event_seat,
    unique (purchase_id, seat_id)
);
-- The last defence: whatever the service does, there is one valid ticket for a seat.
create unique index ticket_one_per_seat on ticket (event_id, seat_id) where state = 'VALID';

create function purchase_takes_allowed_steps() returns trigger language plpgsql as $$
begin
    if tg_op = 'UPDATE' then
        if new.state = old.state then
            return new;
        end if;
        if (old.state, new.state) not in (
                ('PAYING', 'CONFIRMED'), ('PAYING', 'FAILED'), ('PAYING', 'CANCELLING'), ('PAYING', 'REFUNDING'),
                ('CANCELLING', 'CONFIRMED'), ('CANCELLING', 'FAILED'), ('CANCELLING', 'REFUNDING'),
                ('FAILED', 'REFUNDING'), ('CONFIRMED', 'REFUNDING'), ('REFUNDING', 'REFUNDED')) then
            raise exception 'purchase % cannot go from % to %', new.id, old.state, new.state
                using errcode = 'restrict_violation';
        end if;
    elsif new.state <> 'PAYING' then
        raise exception 'a purchase begins with paying' using errcode = 'restrict_violation';
    end if;
    insert into purchase_step (purchase_id, position, state, reason)
        select new.id, count(*) + 1, new.state, new.reason from purchase_step where purchase_id = new.id;
    return new;
end
$$;
-- After, because the first step refers to the new row.
create trigger purchase_steps after insert or update on purchase
    for each row execute function purchase_takes_allowed_steps();

create or replace function event_seat_keeps_its_owner() returns trigger language plpgsql as $$
begin
    if old.state = 'SOLD' and exists (
            select from ticket where event_id = old.event_id and seat_id = old.seat_id and state = 'VALID') then
        raise exception 'seat % is sold', old.seat_id using errcode = 'restrict_violation';
    end if;
    if old.state = 'HELD' and new.hold_id is distinct from old.hold_id and exists (
            select from seat_hold where id = old.hold_id and state in ('ACTIVE', 'PAYING') and expires_at > clock_timestamp()) then
        raise exception 'seat % is held by somebody else', old.seat_id using errcode = 'restrict_violation';
    end if;
    if new.state = 'HELD' and not exists (
            select from seat_hold where id = new.hold_id and state in ('ACTIVE', 'PAYING') and expires_at = new.held_until) then
        raise exception 'seat % must be held as long as its hold', new.seat_id using errcode = 'restrict_violation';
    end if;
    return new;
end
$$;

grant select, insert on purchase, purchase_step, ticket to ${app_role};
grant update (state, reason, next_attempt_at, attempts) on purchase to ${app_role};
grant update (state) on ticket to ${app_role};
