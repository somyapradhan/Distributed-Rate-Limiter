# Setup and test guide

This guide walks through configuring, starting, and testing the rate limiter on
your own machine. It covers a complete Docker Compose run, individual API
checks, automated tests, metrics, and optional load tests.

For a deeper explanation of the algorithm, request flow, Java classes, and
development phases, see
[`PROJECT-ARCHITECTURE-AND-DEVELOPMENT.md`](PROJECT-ARCHITECTURE-AND-DEVELOPMENT.md).

## 1. Prerequisites

For the complete stack:

- Docker Desktop (or Docker Engine) with Docker Compose v2, running and able to
  pull container images.
- Git and a terminal.
- Ports `8090`, `9090`, and `3000` free on the host.

For local Java development without the application container:

- Java 21.
- A reachable Redis server. Local Redis should be available on `localhost:6379`
  unless you set different connection variables.
- The repository's Gradle wrapper (`./gradlew`); a separate Gradle install is
  not required.

For container-backed integration tests, Docker must be running. For load
testing, also install Vegeta; generating targets with the included script
requires PowerShell 7 or Windows PowerShell.

Check the tools:

```sh
java -version
docker --version
docker compose version
docker info
```

Java should report version 21. `docker info` should return server details; a
client version alone does not mean the Docker daemon is running.

## 2. Configure secrets and environment

From the repository root, create a private local `.env` file:

```sh
cp .env.example .env
```

Replace all three placeholder values in `.env` with distinct, strong secrets:

```dotenv
REDIS_PASSWORD=<unique-long-random-redis-password>
RATE_LIMIT_ADMIN_TOKEN=<different-long-random-admin-token>
GRAFANA_ADMIN_PASSWORD=<different-grafana-password>

RATE_LIMIT_CLIENT_IDENTITY_STRATEGY=API_KEY
RATE_LIMIT_TRUSTED_PROXIES=172.28.0.8
RATE_LIMIT_REDIS_FAILURE_POLICY=FAIL_CLOSED
```

Do not commit `.env` or use the example placeholder values outside a throwaway
local test. `.env` is ignored by Git. Compose requires the Redis, admin, and
Grafana passwords to be set. The admin token is separate from client API keys.
You can generate high-entropy values with `openssl rand -hex 32`, then paste
three different outputs into `.env`.
Compose reads `.env` automatically, but your interactive shell does not. In
macOS/Linux, export the values into the current shell too, for the admin
commands later in this guide:

```sh
set -a
. ./.env
set +a
```

The application configuration in `src/main/resources/application.yml` defines
the current rate limits:

| Method and path | Capacity | Refill |
|---|---:|---:|
| `POST /api/orders` | 5 tokens | 1 token/second |
| `GET /api/search` | 20 tokens | 5 tokens/second |
| Other paths | 100 tokens | 10 tokens/second |

These are application configuration defaults. To customize them, edit the
corresponding `RATE_LIMIT_*` placeholders in `application.yml`; Docker Compose
currently does not forward per-endpoint capacity/refill overrides to the app
containers.

Available configuration variables:

| Variable | Meaning | Default |
|---|---|---|
| `REDIS_HOST` | Redis hostname; use `redis` inside Compose | `localhost` |
| `REDIS_PORT` | Redis port | `6379` |
| `REDIS_PASSWORD` | Redis authentication password | Empty for local development; required by Compose |
| `REDIS_CONNECT_TIMEOUT` | Redis connection timeout | `2s` |
| `REDIS_TIMEOUT` | Redis command timeout | `2s` |
| `RATE_LIMIT_REDIS_KEY_PREFIX` | Namespace prefix for bucket keys | `rl` |
| `RATE_LIMIT_DEFAULT_CAPACITY` | Fallback bucket capacity | `100` |
| `RATE_LIMIT_DEFAULT_REFILL_RATE` | Fallback refill tokens/second | `10` |
| `RATE_LIMIT_ORDERS_CAPACITY` | Orders bucket capacity | `5` |
| `RATE_LIMIT_ORDERS_REFILL_RATE` | Orders refill tokens/second | `1` |
| `RATE_LIMIT_SEARCH_CAPACITY` | Search bucket capacity | `20` |
| `RATE_LIMIT_SEARCH_REFILL_RATE` | Search refill tokens/second | `5` |
| `RATE_LIMIT_CLIENT_IDENTITY_STRATEGY` | `API_KEY`, `USER_ID`, `IP`, or `GLOBAL` | `API_KEY` |
| `RATE_LIMIT_API_KEY_HEADER` | Header used for the API key strategy | `X-API-Key` |
| `RATE_LIMIT_TRUSTED_PROXIES` | Comma-separated, exact trusted proxy IPs | Empty |
| `RATE_LIMIT_REDIS_FAILURE_POLICY` | `FAIL_CLOSED` or `FAIL_OPEN` | `FAIL_CLOSED` |
| `RATE_LIMIT_ADMIN_TOKEN` | Secret required for admin API calls | Unset (admin access denied) |

When using Docker Compose, app containers connect to Redis using the service
hostname `redis`. Do not change this to `localhost` inside a container. Compose
currently sets the trusted proxy to its Nginx address, `172.28.0.8`.

## 3. Optional: run the application locally

This mode runs a single Spring Boot process against a local Redis instance. It
is useful for development, but does not test load balancing or shared state
across the three Compose application instances. If you do not already have
Redis installed, start a local, unauthenticated Redis for development:

```sh
docker run --rm -d --name rate-limiter-redis -p 6379:6379 redis:7.4-alpine
```

In another terminal, from the repository root:

```sh
export REDIS_HOST=localhost
export REDIS_PORT=6379
export REDIS_PASSWORD=
export RATE_LIMIT_ADMIN_TOKEN='set-a-local-admin-token'
./gradlew test
./gradlew bootRun
```

Call the app directly at `http://localhost:8080` using the sample requests
below, changing their URL from port `8090` to `8080`. Stop the app with
`Ctrl+C`; stop the Redis container with `docker stop rate-limiter-redis` in
another terminal. Do not use the unauthenticated Redis setup beyond local
development.

## 4. Start the complete Docker Compose stack

Run this from the repository root after setting `.env`:

```sh
docker compose up --build -d
docker compose ps
```

Wait until Redis, all three app containers, Nginx, Prometheus, and Grafana show
healthy/running status. The app containers wait for Redis health; Nginx waits
for all three app health checks.

Check the public Nginx health route and a sample endpoint:

```sh
curl -i http://localhost:8090/healthz

curl -i -H 'X-API-Key: first-test-client' \
  -H 'Content-Type: application/json' \
  --data '{"item":"book","quantity":1}' \
  http://localhost:8090/api/orders
```

The first request should return `202 Accepted`. The JSON order response
contains a generated order ID and `accepted` status; it is a demo response, not
a persisted order. There is intentionally no default client API key to
configure: choose a unique, non-empty value and send it as `X-API-Key`.

Inspect health and the management metrics endpoint directly through Nginx only
if you need to verify the proxy behavior: Nginx intentionally denies public
`/actuator/*` paths. The apps expose management endpoints only to the internal
Compose network. Prometheus scrapes those endpoints from inside that network.

## 5. Check rate limiting and independent buckets

The default orders capacity is five. Send six requests quickly with the same
API key:

```sh
for i in 1 2 3 4 5 6; do
  curl --silent --show-error --output /dev/null \
    --write-out "request $i: %{http_code}\n" \
    -H 'X-API-Key: quota-test-client' \
    -H 'Content-Type: application/json' \
    --data '{"item":"book","quantity":1}' \
    http://localhost:8090/api/orders
done
```

Expected immediately after a fresh bucket is created: five `202` responses,
then a `429`. If the bucket was already used, first reset it using the admin
step below or use a new API key. A bucket has separate state for each client,
HTTP method, and normalized path. For example, these do not share capacity:

- The same API key on `/api/orders` and `/api/search`.
- Two different API keys on `/api/orders`.

Check search independently:

```sh
curl -i -H 'X-API-Key: search-test-client' \
  'http://localhost:8090/api/search?q=rate+limiting'
```

Search returns a demo response with an empty result list. It does not access a
search backend.

Allowed and rejected responses include:

- `X-RateLimit-Limit`: bucket capacity.
- `X-RateLimit-Remaining`: remaining whole tokens.
- `X-RateLimit-Reset`: Unix timestamp in seconds.
- `Retry-After`: seconds to wait, on HTTP `429`.

The `429` body includes `status`, `error`, `message`, `retryAfter`, and
`resetTime`. A Redis outage is an infrastructure failure, not a quota
rejection: the default `FAIL_CLOSED` policy returns `503`. With explicit
`FAIL_OPEN`, a Redis connection failure permits the request and increments a
separate metric.

## 6. Inspect and reset a bucket

Admin calls require `X-Admin-Token` set to the exact
`RATE_LIMIT_ADMIN_TOKEN` value from `.env`. Admin routes return `401` if the
token is absent, invalid, or not configured. These endpoints are protected by
the application even though they are reachable through Nginx.

The admin API takes a SHA-256 hash of the exact API key rather than the raw
credential. On macOS/Linux, calculate it without a trailing newline:

```sh
CLIENT_KEY='quota-test-client'
CLIENT_HASH=$(printf %s "$CLIENT_KEY" | shasum -a 256 | awk '{print $1}')
```

Read the current bucket status:

```sh
curl -i -H "X-Admin-Token: $RATE_LIMIT_ADMIN_TOKEN" \
  "http://localhost:8090/rate-limit/status?clientIdentifierHash=$CLIENT_HASH&method=POST&endpointPath=%2Fapi%2Forders"
```

On PowerShell, calculate the hash with:

```powershell
$clientKey = "quota-test-client"
$bytes = [System.Text.Encoding]::UTF8.GetBytes($clientKey)
$CLIENT_HASH = [Convert]::ToHexString([System.Security.Cryptography.SHA256]::HashData($bytes)).ToLowerInvariant()
```

Reset the bucket to a fresh, full bucket by deleting its Redis key:

```sh
curl -i -X POST http://localhost:8090/rate-limit/reset \
  -H "X-Admin-Token: $RATE_LIMIT_ADMIN_TOKEN" \
  -H 'Content-Type: application/json' \
  --data "{\"clientIdentifierHash\":\"$CLIENT_HASH\",\"method\":\"POST\",\"endpointPath\":\"/api/orders\"}"
```

A successful reset responds with `{"reset":true}`. If there was no bucket to
delete, it responds with `{"reset":false}`. These routes are intended for
administration and should not be exposed without a strong token and appropriate
network controls.

## 7. Run automated tests

From the repository root:

```sh
./gradlew test
```

The unit suite does not require Docker or Redis. It covers the token-bucket
calculation, endpoint rule matching, client identity, trusted proxy handling,
Redis key hashing, filter response behavior, and admin authentication.

`RedisLuaIntegrationTest` uses Testcontainers to run Redis 7 and checks actual
Lua execution, bucket persistence/TTL/refill/reset, independent keys, and
concurrent requests through three independent Redis clients. Docker Desktop or
Docker Engine must be running for these tests to execute. The test class is
configured to skip when Docker is unavailable; a successful Gradle task with
these tests skipped does **not** mean the Redis integration tests ran.

Confirm whether they ran by opening the Gradle test report in a browser:

`build/reports/tests/test/index.html`

or inspect the test task output for skipped Testcontainers tests. For full-stack
multi-instance behavior, also run the Compose check in the next section: the
Testcontainers test uses three Redis clients, not three HTTP application
containers.

## 8. Check the three-instance Compose deployment and dashboards

All three app containers use the same Redis service. To check load-balanced
enforcement, use the same API key repeatedly through Nginx and observe the
shared quota. The `429` should occur when the shared bucket is exhausted,
regardless of which app handled each request.

Check container health and logs:

```sh
docker compose ps
docker compose logs --tail=100 redis app1 app2 app3 nginx
```

Open these local pages:

- Nginx API: `http://localhost:8090`
- Prometheus: `http://localhost:9090`
- Grafana: `http://localhost:3000` (username `admin`, password from `.env`)

In Prometheus, try:

```promql
sum(rate(rate_limiter_requests_total[1m]))
sum(rate(rate_limiter_requests_total{outcome="allowed"}[1m]))
sum(rate(rate_limiter_requests_total{outcome="blocked"}[1m]))
histogram_quantile(0.95, sum by (le) (rate(rate_limiter_request_seconds_bucket[5m])))
sum(rate(rate_limiter_redis_errors_total[1m]))
```

Prometheus can take a scrape interval or two to show data. The provisioned
Grafana dashboard is titled **Distributed API Rate Limiter**. Application
metrics do not include client IDs, API keys, or arbitrary request paths as
labels.

## 9. Run optional Vegeta load tests

Install Vegeta separately (for example, `brew install vegeta` on macOS), then
start the Compose stack and generate the default 1,000-client target file and
shared request body from the `load-testing` directory:

```powershell
./generate-targets.ps1
```

Alternatively, run PowerShell explicitly if needed:

```powershell
pwsh ./generate-targets.ps1
```

Run each requested rate from `load-testing` in a POSIX-compatible shell:

```sh
for rate in 500 1000 1500 2000; do
  vegeta attack -targets=targets.txt -rate="${rate}/s" -duration=60s \
    -timeout=10s -body=request-body.json > "results-${rate}.bin"
  vegeta report -type=json "results-${rate}.bin" > "report-${rate}.json"
  vegeta report "results-${rate}.bin"
done
```

Each run lasts one minute. Keep the `.bin` results and JSON reports so the
actual throughput, request count, errors, 2xx successes, `429` rejections, p50,
p95, p99, and maximum latency can be reviewed. Vegeta output is environment
dependent; do not treat configured request rate as achieved throughput or
claim a benchmark until the reports have been collected. Record host CPU,
memory, Docker limits, and other relevant conditions with results.

## 10. Stop the services and clean up

Stop the Compose services while retaining named volumes:

```sh
docker compose down
```

To also permanently remove Redis, Prometheus, and Grafana persisted data, use
this only if you intend to discard it:

```sh
docker compose down --volumes
```

Remove `.env` when you no longer need the local secrets. Do not share it or
include it in bug reports.

## Troubleshooting

| Symptom | Checks |
|---|---|
| Compose says a variable is unset | Verify `.env` exists in the repository root and all required secrets are non-empty. |
| Docker daemon connection error | Start Docker Desktop/Engine, wait for it to be ready, and recheck `docker info`. |
| App is unhealthy or returns `503` | Check `docker compose logs redis app1 app2 app3`; confirm Redis is healthy and password configuration matches. |
| First request gets `401` | With the default `API_KEY` strategy, send a non-empty `X-API-Key`. |
| Admin endpoint returns `401` | Set the correct `X-Admin-Token`; the header value must match `RATE_LIMIT_ADMIN_TOKEN`. |
| Request returns `429` | This is quota rejection. Use another client key, wait for refill, or reset the bucket. |
| Metrics/dashboard has no samples | Generate requests, wait for Prometheus scrapes, then check target health at `http://localhost:9090/targets`. |
| Port binding fails | Stop the process using the occupied host port or change the corresponding Compose port mapping. |
| Testcontainers tests are skipped | Start Docker and rerun `./gradlew test`; skipped tests are not integration-test evidence. |
