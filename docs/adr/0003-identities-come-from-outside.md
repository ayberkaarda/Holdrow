# ADR-0003: Identities come from outside

Status: accepted

## Context

Limits for each customer only mean something if one person cannot be many. Proving who somebody is, with passwords, mail addresses or phone numbers, is a product of its own.

## Decision

- **The service trusts signed access tokens of an identity provider** (JWT, ES256). It checks signature, issuer, audience and end, and fetches the public keys from the provider.
- **The subject of the token is the customer.** Holds belong to it. Asking for the hold of somebody else gives the same answer as asking for one that does not exist.
- **Looking needs no token.** Events, seats and availability are public.
- **Setting up venues and events needs the scope `catalog:write`.**
- **For the demo the sandbox plays the provider.** It gives a token to everybody who asks. It is a program of its own, so that nothing in the service can hand out identities.

## Alternatives

- **Sessions of the service itself** would need accounts, or let anybody start again as a new customer.
- **A complete identity provider in Compose** takes most of the memory of the demo and shows nothing about ticket sales.

## Consequences

- The limits are as good as the provider: if it gives one person ten accounts, that person can buy ten times the limit.
- A token stays valid until it ends. There is no way to call one back.
