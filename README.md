# search

One search across flights, hotels and rental cars, priced for the customer in their own currency. Called by
`gateway` (`/api/v1/search`). Owned by the Shopping team. Java 21, Spring Boot 3.3.

## How it works

1. The request is normalised (codes upper-cased, defaults applied). If the same search (same customer, since
   prices depend on the loyalty tier) ran in the last `search.recent-ttl` (5 min), the answer comes from the
   recent-search store in Redis (`search:recent:<sha-256 of the request>`, `cached: true`).
2. `flights` (outbound, and return when `returnDate` is set), `hotels` and `cars` are asked for matching items
   **in parallel** (Spring Boot's `applicationTaskExecutor`), up to `search.inventory-limit` each, cheapest first.
   Hotels and cars are searched at the destination for the stay `[departDate, returnDate)` (one night/day
   without a `returnDate`).
3. Each kind's items are priced with **one** `pricing` quote (`POST /quotes`) for the customer. Units:
   travellers for a flight, rooms × nights for a hotel, days for a car. A failed quote is asked for again, up
   to 3 attempts in all.
4. All prices are converted into the customer's currency with **one** `currency` call (`POST /convert`), skipped
   when pricing already answered in that currency.
5. Each kind is sorted by price and the first `search.results-per-kind` (20) are returned.

If one kind's inventory or pricing call fails, that kind comes back empty and is named in `warnings`; a partial
answer is not stored as a recent search. If every requested kind fails, or conversion fails, the answer is `502`.
A Redis failure only skips the recent-search store.

## API

`POST /search`

```
{"customerId":"c-1","currency":"EUR","origin":"LON","destination":"NYC",
 "departDate":"2027-03-12","returnDate":"2027-03-19","travellers":1,"flights":true,"rooms":1,"car":true}
```

| Field | Default | Meaning |
|---|---|---|
| `customerId` | none | signed-in customer (loyalty prices) |
| `currency` | `USD` | the customer's currency |
| `origin`, `destination` | required | 3-letter city codes |
| `departDate` | required | outbound date; hotel check-in and car pickup |
| `returnDate` | none | return flight date; hotel check-out and car drop-off (1–30 days after `departDate`) |
| `travellers` | 1 | seats per flight |
| `flights` | true | search flights |
| `rooms` | 0 | hotel rooms; 0 = no hotel search |
| `car` | false | search rental cars |

Response:

```
{"searchId":"…","currency":"EUR","cached":false,"warnings":[],"searchedAt":"…",
 "flights":[{"id":"FL00002","item":{…as flights returned it…},"price":{"amount":331.40,"currency":"EUR"},"quoteId":"…"}, …],
 "returnFlights":[…],"hotels":[…],"cars":[…]}
```
`price` is the customer's total for the item (all seats / nights / days, taxes, fees and discount included).
Errors are RFC 7807 problem details.

## Configuration

| Env / property | Meaning |
|---|---|
| `FLIGHTS_URL`, `HOTELS_URL`, `CARS_URL`, `PRICING_URL`, `CURRENCY_URL` | `http://<service>.tripforge-shopping.svc.cluster.local:8080` |
| `REDIS_HOST`, `REDIS_PORT` | ElastiCache (TLS on via `spring.data.redis.ssl.enabled` in `deploy/values.yaml`) |
| `REDIS_PASSWORD` | secret `tripforge/perf/search/redis` |
| `search.results-per-kind` | 20 |
| `search.inventory-limit` | 50 items asked from each inventory service |
| `search.recent-ttl` | 5m |

Actuator (port 8080): `health` (liveness/readiness), `info` (git commit), `env`, `prometheus` (with
`http.server.requests` and `http.client.requests` histograms). Logs are JSON on stdout with the trace ID from the
OpenTelemetry agent.

## Build

```
mvn -B -ntp verify     # target/app.jar
```
Deployed with the platform's `tripforge-service` chart and `deploy/values.yaml` + `deploy/values-perf.yaml`.
