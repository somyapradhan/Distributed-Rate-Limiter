# Distributed API Rate Limiter

A Java 21 / Spring Boot service that applies Redis-backed token-bucket limits
consistently across application instances. Every decision is made by one atomic
Redis Lua script. Docker Compose includes three application instances, Nginx,
Prometheus, and Grafana.

## Status and scope

The application, configuration, Lua scripts, request filter, sample routes,
protected administrative routes, Docker files, dashboards, and Vegeta target
generator are implemented. The full Gradle test task completed with 30 tests
passing; its four Redis Testcontainers tests were skipped and remain
unverified. The Docker Compose stack was started with all services healthy.
Manual checks confirmed the configured burst/refill behavior, and the 30-second
Vegeta results below were collected through Nginx.

`POST /api/orders` and `GET /api/search` are demonstration endpoints, not
production order-processing or search backends. Search intentionally returns
an empty result list; order submission returns an accepted response without
persisting an order.

## Architecture

```mermaid
flowchart LR
    C[Client] --> N[Nginx :8090]
    N --> A1[Spring Boot app1]
    N --> A2[Spring Boot app2]
    N --> A3[Spring Boot app3]
    A1 --> R[(Redis 7)]
    A2 --> R
    A3 --> R
    P[Prometheus] --> A1
    P --> A2
    P --> A3
    G[Grafana] --> P
```

The application instances have no local bucket state. They share Redis as the
single source of truth, so the selected Nginx upstream does not affect a
client's quota.

## Token bucket and Redis data

Each bucket tracks integer `tokens` and `last_refill_time` (epoch milliseconds)
in a Redis hash. Redis `TIME` supplies the clock. The Lua script reads state,
refills, checks and consumes one token, saves state, sets expiry, and returns
the decision in the same atomic execution.

Refill is discrete: `elapsedSeconds = floor((now - lastRefillTime) / 1000)`.
The script advances the saved timestamp only by whole elapsed seconds when the
bucket is not full, preserving the sub-second remainder. A full bucket resets
its refill baseline to the current Redis time so idle time is not banked.
Tokens are clamped to capacity and never go negative. `Retry-After` is based
on the next refill boundary and configured refill rate. Expiry is set beyond
the estimated time required to refill, so an expired bucket can safely be
recreated full.

Redis key format:

```text
rl:{<sha256-client-id>}:<HTTP_METHOD>:<normalized-path>
```

The client ID is SHA-256 hashed before use as a key component; query strings
are excluded from the path. Endpoint rules use normalized method/path pairs.
Decision, status inspection, and reset operations are all executed through
Lua scripts.

## Project structure

```text
src/main/java/com/ratelimiter/
  config/       validated configuration properties
  controller/   business and administrative HTTP endpoints
  dto/          immutable request and response records
  exception/    typed request errors
  filter/       rate-limit and admin-token servlet filters
  model/        immutable rate-limit values
  service/      Redis script execution and application services
  util/         key generation and path normalization
src/main/resources/
  application.yml
  lua/          atomic token-bucket, status, and reset scripts
src/test/java/  unit and Docker-optional Redis integration tests
nginx/          round-robin reverse proxy
prometheus/     scrape configuration
grafana/        provisioned dashboard and data source
load-testing/   Vegeta instructions and PowerShell target generator
```

## APIs

All business requests use the configured identity strategy (default:
`API_KEY`, header `X-API-Key`). An absent required identity receives `401`.

| Method | Path | Description |
|---|---|---|
| `POST` | `/api/orders` | Demo order submission (`202` when accepted) |
| `GET` | `/api/search?q=term` | Demo search response |
| `GET` | `/rate-limit/ping` | Protected admin liveness check |
| `GET` | `/rate-limit/status` | Protected bucket inspection |
| `POST` | `/rate-limit/reset` | Protected bucket deletion/reset |
| `GET` | `/actuator/health` | Health and readiness probes |
| `GET` | `/actuator/prometheus` | Prometheus metrics; internal scrape target |

Allowed and rejected requests include `X-RateLimit-Limit`,
`X-RateLimit-Remaining`, and `X-RateLimit-Reset` (Unix seconds). Rejections
return HTTP `429`, a JSON error body, and `Retry-After` in seconds. Redis
connectivity/timeouts return `503` by default rather than being reported as a
normal quota rejection.

Administrative routes require `X-Admin-Token`, set with
`RATE_LIMIT_ADMIN_TOKEN`. If no token is configured, admin access is denied.
The status/reset API accepts `clientIdentifierHash`, not a raw API key, so
credentials are not exposed in request URLs or proxy access logs. Compute the
SHA-256 hex digest of the exact client identifier for administration.

Example:

```sh
CLIENT_HASH=$(printf '%s' 'client-api-key' | shasum -a 256 | awk '{print $1}')
curl -H "X-Admin-Token: $RATE_LIMIT_ADMIN_TOKEN" \
  "http://localhost:8090/rate-limit/status?clientIdentifierHash=$CLIENT_HASH&method=POST&endpointPath=%2Fapi%2Forders"
```

Reset uses the same hash in a JSON body:

```sh
curl -X POST http://localhost:8090/rate-limit/reset \
  -H "X-Admin-Token: $RATE_LIMIT_ADMIN_TOKEN" \
  -H 'Content-Type: application/json' \
  -d "{\"clientIdentifierHash\":\"$CLIENT_HASH\",\"method\":\"POST\",\"endpointPath\":\"/api/orders\"}"
```

## Configuration

Configuration is bound and validated through `RateLimiterProperties`.
`src/main/resources/application.yml` defines defaults and can be overridden
through environment variables:

| Variable | Purpose | Default |
|---|---|---|
| `REDIS_HOST`, `REDIS_PORT`, `REDIS_PASSWORD` | Redis connection | `localhost`, `6379`, empty |
| `REDIS_CONNECT_TIMEOUT`, `REDIS_TIMEOUT` | Redis connection/command timeouts | `2s`, `2s` |
| `RATE_LIMIT_DEFAULT_CAPACITY` | Fallback bucket capacity | `100` |
| `RATE_LIMIT_DEFAULT_REFILL_RATE` | Fallback refill tokens/second | `10` |
| `RATE_LIMIT_ORDERS_CAPACITY`, `RATE_LIMIT_ORDERS_REFILL_RATE` | `POST /api/orders` rule | `5`, `1` |
| `RATE_LIMIT_SEARCH_CAPACITY`, `RATE_LIMIT_SEARCH_REFILL_RATE` | `GET /api/search` rule | `20`, `5` |
| `RATE_LIMIT_CLIENT_IDENTITY_STRATEGY` | `API_KEY`, `USER_ID`, `IP`, or `GLOBAL` | `API_KEY` |
| `RATE_LIMIT_TRUSTED_PROXIES` | Comma-separated trusted proxy IP literals | empty |
| `RATE_LIMIT_REDIS_FAILURE_POLICY` | `FAIL_CLOSED` or `FAIL_OPEN` | `FAIL_CLOSED` |
| `RATE_LIMIT_ADMIN_TOKEN` | Required admin-token secret | unset (admin denied) |

`USER_ID` uses the servlet authenticated principal, never an arbitrary
`X-User-Id` header. `IP` uses `X-Forwarded-For` only when the immediate peer is
an explicitly trusted IP; addresses are walked from nearest to farthest trusted
proxy. Compose assigns Nginx a fixed internal address and trusts that address.
CIDR ranges are not accepted; configure exact proxy IPs.

## Local development

Requirements: Java 21 and a reachable Redis server. Gradle is provided by the
wrapper.

```sh
export REDIS_HOST=localhost
export REDIS_PORT=6379
export RATE_LIMIT_ADMIN_TOKEN='set-a-local-admin-token'
./gradlew test
./gradlew bootRun
```

Use an `X-API-Key` header when calling rate-limited routes. `./gradlew bootJar`
builds the executable JAR.

## Docker Compose

Create a local environment file and replace the example values with distinct,
random secrets:

```sh
cp .env.example .env
docker compose up --build -d
docker compose ps
```

Nginx is at `http://localhost:8090`, Prometheus at
`http://localhost:9090`, and Grafana at `http://localhost:3000`. Grafana's
username is `admin`; its password comes from `GRAFANA_ADMIN_PASSWORD`. Redis
and application ports are internal to the Compose network. Redis persistence
uses the `redis-data` volume. Use `docker compose logs app1 app2 app3 nginx`
for service logs and `docker compose down` to stop the stack.

Nginx round-robins requests among three healthy app services and forwards
standard proxy headers. App instances do not trust forwarded headers at the
servlet-container layer; the client resolver explicitly checks the immediate
peer against configured trusted proxies. Nginx denies public access to
Actuator paths; Prometheus scrapes each app directly on the internal network.

## Metrics and dashboard

Micrometer exports low-cardinality metrics: `rate_limiter_requests` with only
an `outcome` label (`allowed`, `blocked`, `fail_open`),
`rate_limiter_redis_errors`, `rate_limiter_request` latency, and
`rate_limiter_redis_execution` latency. Both latency timers publish histogram
buckets for cross-instance quantiles. No API key, client ID, or arbitrary path
is used as a metric label.

Prometheus scrapes all three instances every five seconds. Grafana provisions
the Prometheus data source and the dashboard at
`grafana/dashboards/rate-limiter-dashboard.json`, which shows throughput,
allowed/blocked traffic, request p50/p95/p99, Redis p95 latency, Redis errors,
and fail-open traffic.

## Tests

```sh
./gradlew test
```

Unit tests cover token refill and timing, endpoint rule matching, client
identity and trusted-proxy resolution, key hashing/normalization, filter
responses, and admin authentication. Redis integration tests use a real
Redis 7 Testcontainer and cover Lua persistence, TTL, reset, independent keys,
and concurrent requests sent through three independent Redis clients. Docker
must be available to Testcontainers; when it is not, those tests are skipped.
The latest recorded run had 30 tests passing and four Redis integration tests
skipped. Do not treat skipped integration tests as passing Redis integration
evidence.

## Load testing and performance

Vegeta sends `POST /api/orders` requests with a fixed JSON body through Nginx
at `http://localhost:8090`. Docker Compose routes traffic across three Spring
Boot instances sharing Redis. Each run below lasted 30 seconds and used the
same target file containing 10,000 distinct API keys.

| Target rate | Requests | Actual throughput | Success | HTTP 202 | P50 | P95 | P99 | Max |
|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 500 req/s | 15,000 | 500.02 req/s | 100% | 15,000 | 0.964 ms | 1.623 ms | 3.314 ms | 9.343 ms |
| 1,000 req/s | 30,000 | 1,000.02 req/s | 100% | 30,000 | 0.445 ms | 0.872 ms | 1.573 ms | 9.025 ms |
| 1,500 req/s | 45,000 | 1,500.02 req/s | 100% | 45,000 | 0.373 ms | 0.613 ms | 1.117 ms | 9.623 ms |
| 2,000 req/s | 60,000 | 2,000.01 req/s | 100% | 60,000 | 0.361 ms | 0.667 ms | 1.158 ms | 12.625 ms |

All responses in these runs were HTTP `202`; Vegeta reported no errors. The
orders bucket is configured for capacity 5 and refill 1 token/second. With
10,000 distinct keys, requests are spread across many independent buckets, so
these results measure the end-to-end high-cardinality request path without
observed quota rejection. They do not measure sustained traffic from one client
or the limiter's rejection behavior under bucket exhaustion.

**Benchmark environment:** MacBook Pro with M5 Pro; services run with Docker
Compose. Host memory and Docker resource allocation were not recorded, so
these results describe this run and are not a general capacity guarantee.

To reproduce the 30-second sweep on macOS, start the Compose stack, then run
from the `load-testing` directory:

```sh
printf '%s' '{"item":"load-test","quantity":1}' > request-body.json
: > targets-10000.txt
for client in $(seq 1 10000); do
  printf 'POST http://localhost:8090/api/orders\nContent-Type: application/json\nX-API-Key: bench-%05d\n\n' "$client" >> targets-10000.txt
done

for rate in 500 1000 1500 2000; do
  vegeta attack -targets=targets-10000.txt -body=request-body.json \
    -rate="${rate}/s" -duration=30s -timeout=10s \
    > "results-30s-${rate}.bin"
  vegeta report "results-30s-${rate}.bin"
done
```

### Observability

Prometheus is available at `http://localhost:9090`, and the provisioned Grafana
dashboard at `http://localhost:3000`. The dashboard includes aggregate
throughput, allowed and blocked request rates, request latency percentiles,
Redis p95 latency, Redis errors, and fail-open traffic. Equivalent Prometheus
queries include:

```promql
sum(rate(rate_limiter_requests_total[1m]))
sum(rate(rate_limiter_requests_total{outcome="allowed"}[1m]))
sum(rate(rate_limiter_requests_total{outcome="blocked"}[1m]))
histogram_quantile(0.95, sum by (le) (rate(rate_limiter_request_seconds_bucket[5m])))
histogram_quantile(0.95, sum by (le) (rate(rate_limiter_redis_execution_seconds_bucket[5m])))
sum(rate(rate_limiter_redis_errors_total[1m]))
```

## Design and operational notes

- Redis Lua is the only decision path; Java's calculator is a stateless
  reference model used for algorithm tests.
- No local bucket cache, distributed lock, or synchronized critical section is
  used.
- Admin credentials are supplied out of band and compared without logging.
- Redis connectivity failures fail closed by default. `FAIL_OPEN` is an
  explicit availability tradeoff and is observable as its own metric outcome.
- The local Compose stack, Nginx endpoint, token exhaustion/refill behavior,
  and the documented Vegeta runs have been exercised. Production deployment
  still requires environment-specific security, availability, and capacity
  validation.

Troubleshooting: check `docker compose ps` for health, ensure `.env` values are
present, inspect Redis health/logs, verify port `8090` is unused, and confirm
that a proxy address in `RATE_LIMIT_TRUSTED_PROXIES` matches the actual
immediate peer seen by the application.
