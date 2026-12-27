-- Each new hold asks how many tickets the customer has for the event.
create index purchase_of_customer_for_event on purchase (event_id, customer);
