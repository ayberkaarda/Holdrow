-- The steps of purchases are written together with what they describe, so they are also the list of what to tell others.
alter table purchase_step
    add column id bigint generated always as identity unique,
    add column published_at timestamptz;
create index purchase_step_unpublished on purchase_step (id) where published_at is null;
grant update (published_at) on purchase_step to ${app_role};
