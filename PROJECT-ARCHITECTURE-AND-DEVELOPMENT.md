# Project architecture and development walkthrough

This document explains how the rate limiter is put together, what each
important class does, why the design is structured this way, how a request
moves through the system, and what was implemented in each development phase.
For a phase-by-phase file inventory, see
[`DEVELOPMENT-PHASE-FILE-MAP.md`](DEVELOPMENT-PHASE-FILE-MAP.md).
For resume/interview answers about design rationale, tradeoffs, challenges,
testing, limitations, and scaling, see
[`RESUME-INTERVIEW-GUIDE.md`](RESUME-INTERVIEW-GUIDE.md).
It is a companion to [`README.md`](README.md) and
[`HOW-TO-SETUP-AND-TEST.md`](HOW-TO-SETUP-AND-TEST.md):

- Use the README for a concise reference to architecture, APIs, and
  configuration.
- Use the setup guide for commands to install prerequisites, run, configure,
  and test the project.
- Use this document to understand the implementation and its trade-offs.

## 1. What the service does

The application evaluates every rate-limited request against a token bucket
stored in Redis. A bucket is scoped to a client identity, HTTP method, and
normalized endpoint path. Each permitted request costs one token. A bucket has
a maximum capacity and earns tokens at a configured whole-token-per-second
rate.

The key distributed-systems decision is that **Redis, not a Spring Boot
instance, owns the authoritative bucket state and makes the decision**. The
three application instances can therefore receive requests in any order
without having separate local counters that drift apart.

In the Compose deployment:

```text
Client
  |
  v
Nginx :8090  -- round-robin --> app1 :8080 --+
                              app2 :8080 ----+--> shared Redis :6379
                              app3 :8080 ----+

Prometheus :9090 scrapes the three apps
Grafana :3000 reads Prometheus
```

The order and search APIs are demonstration endpoints. They exercise the
limiter, but they are not connected to a production order or search backend.

## 2. Request lifecycle: from HTTP to Redis and back

For a normal request such as `POST /api/orders`:

1. **Nginx proxies the request.** It forwards to one of `app1`, `app2`, or
   `app3`, and sets standard forwarding headers. Client identity selection
   still happens in the application.
2. **The filters decide whether to enforce a limit or authenticate admin
   access.** `AdminApiKeyFilter` protects `/rate-limit/**`.
   `RateLimitFilter` skips `/rate-limit/**` and `/actuator/**`; other routes are
   checked against a rule.
3. **The rule is selected.** `EndpointRuleResolver` normalizes the HTTP method
   and path and finds an endpoint-specific rule. If none matches, it uses the
   configured default.
4. **The client is identified.** `ClientIdentifierResolver` applies the
   configured strategy: API key, authenticated servlet principal, client IP,
   or one shared global identity.
5. **The Redis key is generated.** `RedisKeyGenerator` hashes the identity
   using SHA-256, normalizes the method/path, and constructs a key such as:

   ```text
   rl:{<sha256-client-id>}:POST:/api/orders
   ```

   Query parameters are not part of the key.
6. **The request is evaluated atomically.** `RateLimiterService` calls
   `TokenBucketService`, which delegates to `LuaScriptExecutor`. The executor
   sends one Lua script invocation to Redis with the key and rule values.
7. **The filter translates the decision to HTTP.** An allowed request gets
   rate-limit headers and continues to the controller. A rejected request
   stops in the filter and receives HTTP `429`, a JSON body, and `Retry-After`.
   Redis connection/timeout failures instead follow the configured policy:
   `503` by default (`FAIL_CLOSED`) or continue without a quota decision
   (`FAIL_OPEN`).

The token consumption occurs before the request reaches the controller. A
controller or downstream service error does not refund the token.

## 3. Token bucket model and accuracy

Suppose a bucket has capacity 10 and refills at 2 tokens/second. If it has 3
tokens at timestamp `t`, then after 2.6 seconds it has earned 4 tokens, not
5: only complete seconds count. It therefore has 7 tokens before the next
request is evaluated.

The core calculation is:

```text
elapsedSeconds = floor((now - lastRefillTime) / 1000)
tokensToAdd    = elapsedSeconds * refillRate
tokens         = min(capacity, previousTokens + tokensToAdd)
```

The timestamp advances by only the elapsed whole seconds while the bucket is
not full. In the example, 600 milliseconds remain represented in the state;
they are not lost. When the bucket reaches capacity, its refill baseline moves
to the current time, so time spent full cannot be banked for future tokens.

The Lua script additionally:

- Initializes a missing bucket at full capacity.
- Checks stored values and rejects malformed state instead of making a
  success-shaped decision.
- Clamps tokens to the configured capacity and never subtracts tokens unless
  enough are available.
- Calculates retry-after and the time when the bucket will be full again.
- Sets a TTL long enough for the bucket to refill and have a small expiry
  margin. Once the key expires, the next request creates a fresh full bucket.
- Uses Redis `TIME`, so application-instance clock differences do not affect
  decisions.

### Why the decision must be one Lua operation

If Java performed `GET`, calculated locally, then `SET`, two simultaneous
requests could both read the same token count and both consume the same token.
Redis executes the script atomically relative to other Redis commands. Read,
refill, check, consume, state update, expiry update, and decision response are
therefore serialized as a single operation. Application instances do not use
distributed locks, local token counters, or synchronized blocks for quota
correctness.

## 4. Source-code map and class responsibilities

All Java production code is under `src/main/java/com/ratelimiter`. Constructor
injection is used to make dependencies explicit. Model and DTO records are
immutable values; services coordinate behavior; controllers translate HTTP
inputs to services; filters apply cross-cutting request behavior.

### Application and configuration

| Class/file | Responsibility | Why it matters |
|---|---|---|
| `RateLimiterApplication` | Starts Spring Boot and enables scanning of `@ConfigurationProperties` types. | The configuration bean is validated and available to services at startup. |
| `config/RateLimiterProperties` | Binds `rate-limiter.*`: Redis key prefix, default and endpoint rules, client identity, admin token, and Redis failure policy. Nested `Rule`, `ClientIdentity`, `Admin`, and `RedisFailurePolicy` represent those settings. | Centralizes external configuration and validates capacities/refill values before the service starts using them. |
| `src/main/resources/application.yml` | Sets Redis connection, Actuator exposure, histogram settings, logging, default limits, endpoint rules, identity strategy, and environment-variable overrides. | Keeps environment-specific values out of Java source. The endpoint map keys are quoted so Spring preserves strings such as `POST /api/orders`. |
| `build.gradle`, `settings.gradle`, Gradle wrapper | Pin the Java 21 toolchain and Spring Boot build plugins, declare dependencies, and provide a repeatable Gradle entry point. | Builds should not depend on a developer having a particular Gradle installation. |

`RateLimiterProperties.Rule` has positive capacity and refill constraints, with
both bounded to Java/Lua-compatible integer ranges. Endpoint rule values are
converted to immutable `RateLimitRule` instances when the resolver is
constructed. Invalid or malformed endpoint rules fail startup rather than
silently changing behavior.

### Models

| Class | Contents and use |
|---|---|
| `model/BucketState` | `availableTokens` and `lastRefillTimeMillis`; used by the pure Java calculation/reference implementation. It rejects negative state values. |
| `model/BucketStatus` | Administrative inspection result: whether the Redis key exists, available tokens, refill timestamp, and TTL. |
| `model/ClientIdentityStrategy` | The four supported modes: `API_KEY`, `USER_ID`, `IP`, and `GLOBAL`. |
| `model/RateLimitRule` | Immutable capacity and refill-rate pair; validates that both are positive and in range. |
| `model/TokenBucketDecision` | Immutable result: allowed/blocked, remaining tokens, last refill time, retry-after milliseconds, and reset timestamp. |

These are data types rather than service implementations, which makes the
business decisions easier to validate and test separately from HTTP and Redis
plumbing.

### Rate-limit and Redis services

| Class | Responsibility | Effect on request behavior |
|---|---|---|
| `service/EndpointRuleResolver` | Builds a normalized map of `METHOD /path` rules and returns an exact match or default rule. | Ensures the same endpoint spelling/case convention gets the same policy; a missing rule has a predictable fallback. |
| `service/ClientIdentifierResolver` | Resolves the identity according to the selected strategy. For `USER_ID`, it reads `HttpServletRequest.getUserPrincipal()`, not a caller-supplied user header. For `IP`, it only considers `X-Forwarded-For` when the direct peer is explicitly trusted, and walks proxy hops from nearest to farthest. | Prevents arbitrary clients from choosing an identity through an untrusted forwarded header. |
| `util/EndpointPathNormalizer` | Removes query strings, decodes and normalizes paths, removes repeated separators and `.` segments, and resolves `..` segments. It can derive a normalized path from the servlet request while removing the context path. | Prevents query parameters or superficial path differences from creating a new bucket. |
| `util/RedisKeyGenerator` | SHA-256 hashes raw client identity, validates pre-hashed admin identities, uppercases the method, normalizes the path, and builds the namespaced key. | Raw API keys do not appear in Redis key names. Different clients/methods/paths get distinct buckets. |
| `service/RateLimiterService` | Orchestrates identity resolution, normalized path/key creation, and token-bucket consumption for an HTTP request. | Keeps that orchestration out of the filter and controller. |
| `service/TokenBucketService` | Applies a request cost of one token and supplies the selected rule to the Redis executor. | Keeps the public rate-limit operation small while retaining one central default cost. |
| `service/LuaScriptExecutor` | Loads Lua resources from the classpath, executes them through Spring Data Redis/Lettuce, validates and converts script results, and measures Redis operation time. It exposes decision, inspection, and reset operations. | Java does not split a quota decision into multiple Redis round trips. Unexpected script result shapes become explicit errors. |
| `service/RedisAdminService` | Builds the bucket key from the supplied client hash and endpoint, resolves the policy for inspection, and delegates to the executor. | Gives the administrative controller a business-level interface rather than Redis details. |
| `service/TokenBucketCalculator` | A stateless Java reference calculation that mirrors refill and timing rules for deterministic unit tests. | Allows algorithm edge cases to be tested without Redis. **It is not the source of production decisions.** |
| `service/RateLimiterMetrics` | Registers allowed/blocked/fail-open counters, Redis error counter, and request/Redis latency timers with histogram buckets. | Enables cross-instance observation without putting client IDs, keys, or arbitrary paths into metric labels. |

`LuaScriptExecutor` checks that the decision script returns five numeric
values and that the administrative status script returns four. Script
execution failures propagate to the filter; the executor does not turn Redis
errors into allowed requests.

### Lua scripts

The production scripts are in `src/main/resources/lua/`:

| Script | What it does |
|---|---|
| `token_bucket.lua` | Validates arguments, reads Redis server time and bucket hash state, creates/refills/caps the bucket, consumes a token if allowed, computes retry/reset metadata, writes hash state, updates TTL, and returns the decision. |
| `bucket_status.lua` | Reports whether a bucket exists and calculates its current logical token count using Redis time and the supplied rule. It does **not** persist that recalculated token count or update the key TTL; a later consumption performs the persisted refill. |
| `bucket_reset.lua` | Deletes the bucket key and returns Redis's deletion count. Reset means the next request initializes a new full bucket; it does not persist a pre-created full bucket. |

The bucket hash fields are `tokens` and `last_refill_time`. The production
decision script is the only path used to decide whether an ordinary request is
allowed.

### HTTP filters and error response DTOs

| Class | Responsibility |
|---|---|
| `filter/RateLimitFilter` | Skips Actuator and admin paths, times normal request handling, resolves the rule, calls `RateLimiterService`, adds `X-RateLimit-*` headers, and either continues the chain or emits a structured error. It returns `401` if required identity is missing, `429` for an exhausted bucket, and `503` for Redis connectivity/timeout failure under `FAIL_CLOSED`. Under `FAIL_OPEN`, it continues and records that outcome. |
| `filter/AdminApiKeyFilter` | Applies only to `/rate-limit/**`; requires `X-Admin-Token`, rejects access when no token is configured, and compares SHA-256 digests with `MessageDigest.isEqual`. It emits a generic `401` response instead of exposing configuration details. |
| `exception/ClientIdentityException` | Represents a missing required identity and lets the filter distinguish that expected request error from Redis failures. |
| `dto/RateLimitExceededResponse` | Body for a `429`: status, error, safe message, retry-after seconds, and reset time. |
| `dto/RateLimiterUnavailableResponse` | Safe `503` body when rate limiting cannot contact Redis in fail-closed mode. |
| `dto/ClientIdentityRequiredResponse` | Safe `401` body when the selected identity is unavailable. |
| `dto/AdminUnauthorizedResponse` | Generic administrative `401` body. |

The rate-limit filter deliberately contains no Lua or Redis command logic. It
only connects HTTP semantics to service results.

### Controllers, demo services, and API DTOs

| Class | Responsibility |
|---|---|
| `controller/OrderController` | Maps `POST /api/orders`, validates the JSON request, delegates to `OrderService`, and responds with `202 Accepted`. |
| `service/OrderService` | Returns a generated ID and `"accepted"` status. This is a demo response only; it does not write to an order database. |
| `dto/OrderRequest` | Immutable order request with a non-blank item and positive quantity. |
| `dto/OrderResponse` | Immutable response containing order ID and status. |
| `controller/SearchController` | Maps `GET /api/search?q=...`, validates that `q` is non-blank, and delegates to `SearchService`. |
| `service/SearchService` | Returns the query with an empty result list; it does not connect to a search backend. |
| `dto/SearchResponse` | Immutable query and result-list response. |
| `controller/RateLimitAdminController` | Maps protected admin ping, bucket-status, and bucket-reset endpoints. Validates parameters/body and converts the service model to response DTOs. |
| `dto/BucketAdminRequest` | Admin reset input: SHA-256 client identifier hash, method, and endpoint path. |
| `dto/BucketStatusResponse` | Admin status output: existence, current logical tokens, refill time, and TTL. |
| `dto/BucketResetResponse` | Reports whether Redis actually deleted a key. |
| `dto/StatusResponse` | Small status object used by admin ping. |

Administrative methods require `X-Admin-Token`. Status and reset expect the
client identifier's lower-case SHA-256 hex digest, not a raw API key. Status
and reset are operational tools and should be exposed only to authorized
operators.

### Test classes

Tests live under `src/test/java/com/ratelimiter`:

| Test class | Main behavior checked |
|---|---|
| `service/TokenBucketCalculatorTest` | Full-bucket consumption, exhaustion, whole-second refill, fractional-time preservation, capacity clamping, retry-after, and invalid rules. |
| `service/ClientIdentifierResolverTest` | API key, authenticated principal, untrusted forwarded header rejection, trusted proxy chains, and invalid/missing identity. |
| `service/EndpointRuleResolverTest` | Normalized configured rule lookup, default fallback, and malformed rule rejection. |
| `util/RedisKeyGeneratorTest` | Stable SHA-256 key, method/path normalization, query exclusion, equivalent-path behavior, hashed admin inputs, and invalid namespace/method. |
| `filter/RateLimitFilterTest` | Allowed headers/chain continuation, 429 JSON and retry header, fail-closed 503, configured fail-open, and Actuator bypass. |
| `filter/AdminApiKeyFilterTest` | Token required, valid token accepted, and admin auth not applied to business paths. |
| `service/BusinessServicesTest` | Demo order/search service output. |
| `RateLimiterApplicationTests` | Spring application context startup. |
| `integration/RedisLuaIntegrationTest` | Real Redis 7 Lua execution, hash persistence/TTL/reset, independent keys, refill/expiry, and concurrent calls from three independent Redis clients sharing one container. |

The integration test's three clients are three Redis client connections, not
three running Spring Boot containers. It verifies shared Redis atomicity from
independent clients; the Compose topology separately configures three app
containers to share the same Redis service. Full Compose runtime behavior
requires actually starting Docker Compose.

## 5. Development phases: what was built and why

The phases below describe the logical implementation sequence followed while
building the project, from its initial starter state to the current
implementation. They are a development walkthrough, **not a claim that each
phase corresponds to a separate Git commit**.

### Phase 1 — Project initialization

**What was done:** Established the Gradle wrapper/build, Java 21 toolchain,
Spring Boot application entry point, package structure, and initial
configuration.

**Why:** A repeatable build and a clear separation into `config`, `controller`,
`dto`, `exception`, `filter`, `model`, `service`, and `util` packages provide a
stable foundation for implementing features incrementally.

**How it affects functionality:** This phase makes the service startable and
ensures Spring can discover components and bind validated configuration. It
does not yet make quota decisions by itself.

### Phase 2 — Token-bucket calculation

**What was done:** Added `BucketState`, `TokenBucketDecision`,
`TokenBucketCalculator`, `RateLimitRule`, and unit tests for initial state,
consumption, exhaustion, refill, capacity, fractional seconds, and retry time.

**Why:** The algorithm's tricky edge cases should be expressed and tested
before adding network and Redis behavior.

**How it affects functionality:** It documents the intended arithmetic and
provides a deterministic unit-test oracle. It is not used to make live
production decisions, because calculating against process-local state would
break distributed consistency.

### Phase 3 — Atomic Redis Lua execution

**What was done:** Added `token_bucket.lua`, `LuaScriptExecutor`, Redis hash
state, Redis server time, expiry, decision result parsing, and separate Lua
scripts for administrative status and reset.

**Why:** A Redis read/calculate/write sequence split across commands is
vulnerable to races. Lua makes each quota decision a single atomic Redis
operation.

**How it affects functionality:** App instances now share one quota state. A
request reaching any instance observes previous token consumption from all
the others. Redis errors are explicit instead of being silently treated as
allowed requests.

### Phase 4 — Rate-limiting service layer

**What was done:** Added `ClientIdentifierResolver`, `RedisKeyGenerator`,
`EndpointPathNormalizer`, `TokenBucketService`, `RateLimiterService`,
`EndpointRuleResolver`, and `RedisAdminService`.

**Why:** Identity selection, key construction, rule matching, and Redis
execution are separate responsibilities and can be unit tested independently.

**How it affects functionality:** Limits become independently keyed by
identity, method, and normalized path. API keys are hashed before key
construction, query parameters are excluded, and endpoint-specific policies
can be selected.

### Phase 5 — Externalized configuration

**What was done:** Added `RateLimiterProperties` and environment-variable
binding in `application.yml` for limits, Redis, identity, proxy trust, admin
token, and Redis failure policy. Added validation for rules and key namespace.

**Why:** Changing an environment's policy should not require modifying Java
code, and invalid values should fail clearly at startup.

**How it affects functionality:** The default policy, endpoint quotas, client
identity mode, Redis endpoint, and failure behavior can be tuned per
environment. Current sample rules are 5 tokens/1 token per second for orders,
20/5 for search, and 100/10 for unmatched endpoints.

### Phase 6 — HTTP filter integration

**What was done:** Added `RateLimitFilter` and structured DTOs for
unauthorized identity, rate-limit rejection, and Redis unavailability.

**Why:** Rate limiting should apply consistently before business controllers
run and should not be reimplemented in each route.

**How it affects functionality:** Allowed requests continue to application
code and receive quota headers; exhausted requests stop at the filter with
HTTP 429 and a retry time. Redis failure is distinguishable as 503 by default.
Admin and Actuator paths are excluded from normal request quotas.

### Phase 7 — Business and administrative APIs

**What was done:** Added demo order/search APIs, the `/rate-limit/ping`,
`/rate-limit/status`, and `/rate-limit/reset` operations, `AdminApiKeyFilter`,
and their DTOs/services.

**Why:** Business routes give the limiter concrete requests to protect;
administrative operations are useful for inspecting and resetting a bucket
without exposing raw client credentials.

**How it affects functionality:** Operators can inspect or delete one client's
bucket using its SHA-256 identifier, method, and path. Admin endpoints require
the configured `X-Admin-Token`. The business services remain demos and do not
persist orders or execute real searches.

### Phase 8 — Unit and Redis integration testing

**What was done:** Added isolated unit tests and a Testcontainers integration
suite using actual Redis 7. The integration suite creates three independent
Lettuce clients and sends concurrent operations through them against the same
Redis bucket.

**Why:** Unit tests catch deterministic algorithm and request-handling defects;
only real Redis can establish that the Lua scripts execute, persist hashes,
expire keys, and serialize concurrent decisions correctly.

**How it affects functionality:** The test suite records expected edge-case
behavior and exercises the shared-state path. In the last recorded run, the
build/test task succeeded with 30 tests passing and four Redis Testcontainers
tests skipped because a Docker daemon was unavailable. Thus, those skipped
integration tests were not verified in that run.

### Phase 9 — Docker application packaging and Compose

**What was done:** Added a multi-stage Java 21 `Dockerfile`, `.dockerignore`,
environment example, and Compose services for Redis and three application
instances, with persistent volumes, health checks, and an isolated network.

**Why:** Reproducible containers make it practical to run the same app topology
locally and ensure all application instances use one Redis service name rather
than local in-memory state.

**How it affects functionality:** The app images are built from the project
and run as a non-root user. Compose configures each app with Redis host
`redis`. Required credentials are read from `.env`, not embedded in source.
Compose configuration syntax was validated, but full Docker startup was not
verified in the recorded environment.

### Phase 10 — Nginx load balancing

**What was done:** Added Nginx configuration with a three-instance upstream,
round-robin routing, proxy forwarding headers, a health route, and protection
against public Actuator access.

**Why:** The system's core goal is that rate limits remain consistent when
requests are distributed among independent app instances.

**How it affects functionality:** Clients use one entry point on port 8090.
Nginx selects an app instance while Redis remains the shared quota authority.
The deployment configures Nginx at a fixed internal IP so the app can trust
the proxy only for forwarded-client resolution. Actual Nginx-to-app
distribution requires running the Compose stack and was not verified in the
recorded environment.

### Phase 11 — Metrics, Prometheus, and Grafana

**What was done:** Added Micrometer counters and histograms, Actuator health
and Prometheus endpoints, Prometheus scrape configuration for all three apps,
Grafana datasource/dashboard provisioning, and Compose services.

**Why:** Operators need to distinguish normal blocks from failures and see
latency and volume across all instances without collecting sensitive,
high-cardinality identities.

**How it affects functionality:** The app exposes allowed, blocked, and
fail-open outcomes; Redis errors; request latency; and Redis execution
latency. Prometheus scrapes each app and Grafana presents the dashboard.
PromQL/dashboard files were checked, but live scraping and dashboard behavior
require a running stack and were not verified in the recorded environment.

### Phase 12 — Load-testing support

**What was done:** Added a PowerShell Vegeta target generator for 1,000
different client API keys and instructions for 500, 1,000, 1,500, and 2,000
requests/second runs.

**Why:** A configured target request rate is not proof of actual throughput;
benchmark output must include measured latency, status codes, errors, and
achieved throughput.

**How it affects functionality:** Developers can produce repeatable test
inputs and preserve Vegeta result files. No performance number is claimed:
the benchmark was not run in the recorded environment.

### Phase 13 — Documentation and handoff

**What was done:** Maintained the project README, added the step-by-step setup
guide, and created this architecture/development walkthrough.

**Why:** Operators need reproducible commands; developers need an explanation
of class responsibilities, algorithm choices, and verification limits.

**How it affects functionality:** Documentation does not alter runtime
behavior, but helps users configure and test it correctly and prevents
unverified Docker or performance behavior from being presented as proven.

## 6. API behavior and examples

| Method/path | Purpose | Important behavior |
|---|---|---|
| `POST /api/orders` | Demo order submission | Requires configured client identity; validates `item` and positive `quantity`; returns 202 after the limiter allows it. |
| `GET /api/search?q=term` | Demo search | Requires configured client identity and non-blank `q`; response contains an empty results list. Query value does not change the bucket key. |
| `GET /rate-limit/ping` | Admin liveness check | Requires `X-Admin-Token`. |
| `GET /rate-limit/status` | Inspect a bucket | Requires admin token and `clientIdentifierHash`, `method`, and `endpointPath`. |
| `POST /rate-limit/reset` | Delete a bucket | Requires admin token and a JSON `BucketAdminRequest`; next use starts with a full bucket. |
| `GET /actuator/health` | Health endpoint | Skipped by request rate limiting; Nginx denies public `/actuator/**` access in Compose. |
| `GET /actuator/prometheus` | Metrics scrape endpoint | Skipped by request rate limiting; intended for internal Prometheus scraping. |

Normal responses carry:

- `X-RateLimit-Limit`
- `X-RateLimit-Remaining`
- `X-RateLimit-Reset` (Unix seconds)
- `Retry-After` on HTTP 429

The `429` body includes `status`, `error`, `message`, `retryAfter`, and
`resetTime`. A missing required client identity returns 401. Redis connectivity
or timeout errors return 503 in the default fail-closed mode; unexpected
application errors are not disguised as normal quota rejections.

## 7. Identity, key format, and security considerations

### Identity strategies

- **`API_KEY`:** Reads the configured header, default `X-API-Key`. The client
  identity is hashed before it becomes part of a Redis key.
- **`USER_ID`:** Uses the authenticated servlet principal. This requires an
  upstream/application authentication mechanism to populate the principal;
  merely sending `X-User-Id` is not sufficient.
- **`IP`:** Starts from the direct peer IP. It reads `X-Forwarded-For` only if
  that peer matches a configured trusted proxy. Trusted proxy configuration
  accepts literal IP addresses, not CIDR ranges.
- **`GLOBAL`:** Uses one global identity. Since method and endpoint remain in
  the key, this produces a shared quota per method/path across all callers,
  rather than one bucket for the entire service.

### Key details

The client component is the lower-case SHA-256 digest of the exact identity
string (UTF-8). The Redis key places the digest in braces, for example:

```text
rl:{<64-character-sha256>}:GET:/api/search
```

The braces are Redis hash-tag notation. Method and normalized path remain
separate key components. Query strings are excluded so `?q=one` and `?q=two`
share the endpoint quota.

Hashing helps prevent a raw API key from appearing in Redis key names, but it
does not replace secret management or transport security. Use TLS and
appropriate access controls in real deployments. The admin token is a bearer
credential and should only be sent over a trusted network/TLS connection.

## 8. Deployment and observability pieces

| File/resource | Function |
|---|---|
| `Dockerfile` | Builds the app JAR in a Java 21 build stage and copies it into a smaller Java 21 runtime image; the runtime uses a non-root user. |
| `docker-compose.yml` | Defines Redis, three app replicas, Nginx, Prometheus, and Grafana; wires health dependencies, network, environment, exposed ports, and named volumes. |
| `nginx/nginx.conf` | Routes requests to app1/app2/app3, forwards request/proxy metadata, and hides Actuator paths from public clients. |
| `prometheus/prometheus.yml` | Scrapes `/actuator/prometheus` from all three app containers every five seconds. |
| `grafana/provisioning/datasources/prometheus.yml` | Configures Prometheus as Grafana's provisioned data source. |
| `grafana/provisioning/dashboards/rate-limiter.yml` | Loads the checked-in dashboard definition into Grafana. |
| `grafana/dashboards/rate-limiter-dashboard.json` | Graphs requests, allowed/blocked traffic, request percentiles, Redis latency/errors, and fail-open traffic. |
| `.env` | Shows required local secret names and example strategy settings; replace placeholders before Compose use. |
| `load-testing/generate-targets.ps1` | Generates Vegeta targets with distinct API keys so a load test is not only exercising one client's bucket. |

The application containers have no host-published port; Nginx is the public
application entry point. Redis and app communication stay on the Compose
network. Prometheus and Grafana are exposed on host ports 9090 and 3000 for
local observability.

## 9. Testing and verification: what the evidence means

Run unit and available integration tests with:

```sh
./gradlew test
```

The Java unit tests validate algorithm and request behavior without requiring
Redis. The Testcontainers integration tests require a functioning Docker
daemon. Because the integration class is configured to be disabled without
Docker, Gradle can complete successfully while those tests are skipped; check
the Gradle test report rather than inferring that all integration behavior
ran.

The last recorded build/test verification completed successfully with 30
tests passing and 4 Docker-dependent Redis tests skipped. Additional recorded
checks included Gradle `bootJar`, Compose configuration parsing, dashboard
JSON parsing, Redis script/manual HTTP checks against a locally available
Redis, and `git diff --check`. The manual HTTP check observed allowed requests
followed by a 429, and admin status/reset and metrics were exercised. The
following were **not** verified in that environment:

- Testcontainers against Redis 7, because Docker was unavailable.
- Starting the complete Docker Compose stack.
- Nginx load balancing across three running Spring Boot containers.
- A Vegeta load benchmark or any throughput/latency target.

These limits matter: a Redis unit-like client integration is not identical to
three full application containers, and Compose syntax validation is not the
same as a successful deployment.

## 10. Current scope and follow-on work

The repository is a working rate-limiter implementation and local deployment
definition, but it should not be interpreted as a complete production API
platform. The order and search endpoints are examples; they do not persist
business data. Authentication for `USER_ID` must be supplied by an actual
authentication layer. Deployment hardening such as TLS termination, secrets
management, network policy, Redis high availability, backup/restore, and
production access controls must be designed for the target environment.

Before making a production readiness or throughput claim, run the Docker
integration tests, start and exercise the complete Compose stack, verify
Prometheus target health and Grafana panels, and run repeatable load tests on
documented hardware/resource limits. See
[`HOW-TO-SETUP-AND-TEST.md`](HOW-TO-SETUP-AND-TEST.md) for the corresponding
commands and test workflow.
