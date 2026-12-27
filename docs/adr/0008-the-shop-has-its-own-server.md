# ADR-0008: The shop has its own server

Status: accepted

## Context

Customers buy in a browser. The API needs an access token, and whoever gets hold of a token can buy and cancel in the name of its owner. A script that should not be on the page could read a token from the browser's storage.

## Decision

- **The shop is a Next.js app, and the browser talks only to it.** The access token is in a cookie that scripts cannot read. The shop adds it to requests for the service.
- **It passes on a fixed list of paths and methods**, put together from checked parts. Setting up halls and events is not on it. A new endpoint of the service is not reachable through the shop until somebody adds it.
- **Requests that change something must come from a page of the shop.** Browsers say so in `Sec-Fetch-Site` or `Origin`.
- **The service counts requests for the customer's address, not for the shop's.** The shop sends the address of the connection and drops what the browser claims. Behind proxies, the setting `PROXIES` says how many entries of `X-Forwarded-For` can be believed.
- **Pages arrive with their data.** Event, seats and the customer's hold are read on the server. What changes while somebody looks is asked for by the browser.
- **The state of a purchase is never kept in the browser.** After a reload the page asks the service for the hold and the purchase, and shows what is true now.

The decision about seats, prices, times and limits stays with the service. The shop explains its answers.

## Consequences

- One more process to run, and one more hop for each request.
- The rate limits only work for single customers if the service believes the shop's `X-Forwarded-For`, and nobody else's. The service must not be reachable from outside past the shop or a proxy that sets the header.
- The API does not know in which time zone a hall is. The shop has one setting for all halls.
- Signing in is a demonstration. For real customers the shop would start a sign-in at an identity provider instead and keep the token in the same way.
