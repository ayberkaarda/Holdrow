# The shop

A Next.js app in front of the Holdrow API. The browser only talks to this server. It keeps the access token in a cookie
that scripts cannot read, and passes a fixed list of requests on to the service (`src/server/paths.ts`).

    pnpm install
    pnpm dev          # http://localhost:3000, needs the service and the sandbox
    pnpm lint && pnpm typecheck && pnpm test
    pnpm build && pnpm start
    pnpm e2e          # after a build, against the running service with the sample data
    pnpm api          # makes src/api/schema.ts from ../docs/openapi.json

The browser of the end-to-end tests is installed once with `pnpm exec playwright install chromium`.

All settings are read at run time, so one image runs everywhere.

| Variable  | Default                  | Meaning                                                               |
| --------- | ------------------------ | --------------------------------------------------------------------- |
| `API`     | `http://localhost:28081` | The service                                                           |
| `SANDBOX` | `http://localhost:28070` | Gives out tokens for the demo sign-in                                 |
| `ZONE`    | `Europe/Berlin`          | The time zone of the halls. The API does not know it                  |
| `PROXIES` | `0`                      | How many proxies of our own are in front, see `src/server/address.ts` |
| `PORT`    | `3000`                   | Where the shop listens                                                |

`GET /health` says whether the shop itself runs. It does not ask the service.
