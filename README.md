# Holdrow

A ticket booking backend for sales where thousands of people want the same seats within seconds. No seat is sold twice, several seats are held together or not at all, and a hold ends on time.

Work in progress: catalog, seat inventory and holds are done. Checkout, further hold strategies and the waiting room follow. See [docs/architecture.md](docs/architecture.md) for the plan and [docs/adr](docs/adr) for the decisions.

## Quick start

Needs Docker with Compose.

```sh
docker compose up -d --build --wait server && docker compose run --rm seed
scripts/smoke.sh
```

The API is documented at http://localhost:8080/docs. The sandbox gives a token to everybody who asks:

```sh
curl -s localhost:8070/tokens -H 'Content-Type: application/json' -d '{"subject":"anna"}'
```

## Development

Needs JDK 25 and Docker, because the tests use a real PostgreSQL.

```sh
./gradlew build
```

## License

[MIT](LICENSE)
