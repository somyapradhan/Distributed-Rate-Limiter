# Development phase file map

This document maps repository files to the development phases described in
[`PROJECT-ARCHITECTURE-AND-DEVELOPMENT.md`](PROJECT-ARCHITECTURE-AND-DEVELOPMENT.md).
It is intended to answer: **which files belong to each phase, and what role
did they play?**

## Important note about phase history

The project was built incrementally, but the repository does not contain a
separate commit or saved file manifest for every phase. The groupings below are
therefore a **logical phase-to-file map based on the files' responsibilities**,
not an exact chronology of when each individual file was written. Files can
also have been refined in more than one phase.

`AGENTS.md` was an existing project instruction file and is not listed as a
file created by a development phase.

## Phase 1 — Project initialization

**Purpose:** Establish the Java 21 / Spring Boot Gradle application and its
initial configuration/package layout.

**Added:**

- `build.gradle` — Gradle plugins, Java 21 toolchain, runtime and test
  dependencies.
- `settings.gradle` — Gradle project name.
- `gradlew` and `gradlew.bat` — wrapper entry points for Unix-like systems and
  Windows.
- `gradle/wrapper/gradle-wrapper.jar` and
  `gradle/wrapper/gradle-wrapper.properties` — Gradle wrapper implementation
  and distribution configuration.
- `src/main/java/com/ratelimiter/RateLimiterApplication.java` — Spring Boot
  application entry point.
- `src/main/java/com/ratelimiter/config/package-info.java`
- `src/main/java/com/ratelimiter/controller/package-info.java`
- `src/main/java/com/ratelimiter/dto/package-info.java`
- `src/main/java/com/ratelimiter/exception/package-info.java`
- `src/main/java/com/ratelimiter/filter/package-info.java`
- `src/main/java/com/ratelimiter/model/package-info.java`
- `src/main/java/com/ratelimiter/service/package-info.java`
- `src/main/java/com/ratelimiter/util/package-info.java`
- `src/main/resources/application.yml` — initial Spring application and
  external configuration structure; expanded in later phases.
- `src/test/java/com/ratelimiter/RateLimiterApplicationTests.java` — verifies
  the application context can load.

**Modified across development:** `README.md` was kept current as features and
operations were added; see Phase 13 for its documentation role.

## Phase 2 — Token-bucket model and calculation

**Purpose:** Define the bucket values and make the discrete refill arithmetic
testable independently of Redis and HTTP.

**Added:**

- `src/main/java/com/ratelimiter/model/BucketState.java` — available token
  count and last-refill timestamp.
- `src/main/java/com/ratelimiter/model/RateLimitRule.java` — immutable
  capacity/refill-rate pair with validation.
- `src/main/java/com/ratelimiter/model/TokenBucketDecision.java` — immutable
  decision and timing metadata.
- `src/main/java/com/ratelimiter/service/TokenBucketCalculator.java` —
  stateless reference calculation for whole-second refill, capacity, and
  retry/reset timing.
- `src/test/java/com/ratelimiter/service/TokenBucketCalculatorTest.java` —
  algorithm edge-case tests.

## Phase 3 — Atomic Redis Lua execution

**Purpose:** Move production bucket decisions into Redis and perform each
decision atomically.

**Added:**

- `src/main/resources/lua/token_bucket.lua` — production atomic read/refill/
  decide/consume/persist/expire operation.
- `src/main/resources/lua/bucket_status.lua` — non-consuming administrative
  bucket inspection.
- `src/main/resources/lua/bucket_reset.lua` — bucket deletion.
- `src/main/java/com/ratelimiter/service/LuaScriptExecutor.java` — loads and
  invokes scripts through Spring Data Redis and validates their return values.
- `src/main/java/com/ratelimiter/model/BucketStatus.java` — status result
  returned from bucket inspection.
- `src/main/java/com/ratelimiter/service/RateLimiterMetrics.java` — introduced
  to measure Redis script latency/errors; extended with request metrics in the
  observability phase.
- `src/test/java/com/ratelimiter/integration/RedisLuaIntegrationTest.java` —
  real-Redis script, persistence, TTL, reset, refill, independence, and
  concurrency coverage; Docker-dependent tests can be skipped if Docker is
  unavailable.

## Phase 4 — Rate-limiting services, identity, and keys

**Purpose:** Connect a request identity and endpoint to a consistent Redis
bucket without putting the decision logic in the HTTP filter.

**Added:**

- `src/main/java/com/ratelimiter/model/ClientIdentityStrategy.java` — supported
  identity modes.
- `src/main/java/com/ratelimiter/service/ClientIdentifierResolver.java` —
  API key, authenticated principal, IP, and global identity resolution;
  trusted-proxy checks for forwarded addresses.
- `src/main/java/com/ratelimiter/service/EndpointRuleResolver.java` — maps a
  normalized method/path to the configured endpoint rule or the default.
- `src/main/java/com/ratelimiter/service/TokenBucketService.java` — supplies
  the request cost and policy to the Lua executor.
- `src/main/java/com/ratelimiter/service/RateLimiterService.java` —
  orchestrates identity resolution, key generation, and token consumption.
- `src/main/java/com/ratelimiter/util/EndpointPathNormalizer.java` — removes
  query strings and normalizes endpoint paths.
- `src/main/java/com/ratelimiter/util/RedisKeyGenerator.java` — hashes client
  identities and generates namespaced, method/path-scoped Redis keys.
- `src/test/java/com/ratelimiter/service/ClientIdentifierResolverTest.java`
- `src/test/java/com/ratelimiter/service/EndpointRuleResolverTest.java`
- `src/test/java/com/ratelimiter/util/RedisKeyGeneratorTest.java`

## Phase 5 — Externalized and validated configuration

**Purpose:** Allow deployment-specific limits, Redis settings, identities, and
failure behavior to be configured without changing application code.

**Added or expanded:**

- `src/main/java/com/ratelimiter/config/RateLimiterProperties.java` — typed
  and validated configuration for endpoint rules, default rule, client
  identity, Redis key prefix, admin token, and Redis failure policy.
- `src/main/resources/application.yml` — expanded with Redis connection
  settings, rule defaults and endpoint rules, environment overrides, Actuator,
  histogram, and logging configuration.
- `src/main/java/com/ratelimiter/service/EndpointRuleResolver.java` —
  converts validated configuration into normalized runtime rules.

`EndpointRuleResolver.java` and `application.yml` first appear in the logical
service/configuration phases above; they are listed here as expanded
configuration surfaces rather than duplicate files.

## Phase 6 — HTTP filter integration

**Purpose:** Apply limits consistently before controller execution and map
decisions and infrastructure errors to HTTP responses.

**Added:**

- `src/main/java/com/ratelimiter/filter/RateLimitFilter.java` — identifies
  paths/rules, invokes the rate-limit service, sets headers, stops rejected
  requests, and applies fail-open/fail-closed behavior.
- `src/main/java/com/ratelimiter/exception/ClientIdentityException.java` —
  represents a missing required identity.
- `src/main/java/com/ratelimiter/dto/RateLimitExceededResponse.java` — 429
  JSON body.
- `src/main/java/com/ratelimiter/dto/RateLimiterUnavailableResponse.java` —
  safe 503 JSON body for fail-closed Redis errors.
- `src/main/java/com/ratelimiter/dto/ClientIdentityRequiredResponse.java` —
  safe 401 JSON body.
- `src/test/java/com/ratelimiter/filter/RateLimitFilterTest.java` — allowed,
  blocked, missing-identity/infrastructure behavior and headers.

## Phase 7 — Business and administrative APIs

**Purpose:** Add sample endpoints that exercise the limiter and protected
operations for inspecting/resetting a bucket.

**Added:**

- `src/main/java/com/ratelimiter/controller/OrderController.java`
- `src/main/java/com/ratelimiter/service/OrderService.java`
- `src/main/java/com/ratelimiter/dto/OrderRequest.java`
- `src/main/java/com/ratelimiter/dto/OrderResponse.java`
- `src/main/java/com/ratelimiter/controller/SearchController.java`
- `src/main/java/com/ratelimiter/service/SearchService.java`
- `src/main/java/com/ratelimiter/dto/SearchResponse.java`
- `src/main/java/com/ratelimiter/controller/RateLimitAdminController.java`
- `src/main/java/com/ratelimiter/service/RedisAdminService.java`
- `src/main/java/com/ratelimiter/dto/BucketAdminRequest.java`
- `src/main/java/com/ratelimiter/dto/BucketStatusResponse.java`
- `src/main/java/com/ratelimiter/dto/BucketResetResponse.java`
- `src/main/java/com/ratelimiter/dto/StatusResponse.java`
- `src/main/java/com/ratelimiter/filter/AdminApiKeyFilter.java` — requires
  the configured admin token for `/rate-limit/**`.
- `src/main/java/com/ratelimiter/dto/AdminUnauthorizedResponse.java`
- `src/test/java/com/ratelimiter/filter/AdminApiKeyFilterTest.java`
- `src/test/java/com/ratelimiter/service/BusinessServicesTest.java`

The business service classes are intentionally examples: the order service
does not persist orders, and the search service returns an empty result list.

## Phase 8 — Unit and Redis integration testing

**Purpose:** Verify logic at the unit boundary and Lua behavior against actual
Redis instead of mocking atomicity.

**Added across the test phases:**

- `src/test/java/com/ratelimiter/RateLimiterApplicationTests.java`
- `src/test/java/com/ratelimiter/service/TokenBucketCalculatorTest.java`
- `src/test/java/com/ratelimiter/service/ClientIdentifierResolverTest.java`
- `src/test/java/com/ratelimiter/service/EndpointRuleResolverTest.java`
- `src/test/java/com/ratelimiter/util/RedisKeyGeneratorTest.java`
- `src/test/java/com/ratelimiter/filter/RateLimitFilterTest.java`
- `src/test/java/com/ratelimiter/filter/AdminApiKeyFilterTest.java`
- `src/test/java/com/ratelimiter/service/BusinessServicesTest.java`
- `src/test/java/com/ratelimiter/integration/RedisLuaIntegrationTest.java`
- `build.gradle` — test dependencies and JUnit Platform configuration.

This phase is a cross-cutting test milestone: most test files were introduced
alongside the implementation they test, then form the aggregate validation
suite here.

## Phase 9 — Docker packaging and Compose

**Purpose:** Package and orchestrate three app instances with shared Redis and
local observability services.

**Added:**

- `Dockerfile` — multi-stage Java 21 image build and non-root runtime.
- `.dockerignore` — excludes irrelevant/local files from Docker build context.
- `.env` — documents required local secret variables and defaults;
  copy to an untracked `.env` for Compose use.
- `docker-compose.yml` — Redis, app1/app2/app3, Nginx, Prometheus, Grafana,
  health checks, network, and named volumes.
- `.gitignore` — excludes local secrets and generated/build files.

## Phase 10 — Nginx load balancing

**Purpose:** Provide a single entry point and distribute requests across the
three app containers.

**Added:**

- `nginx/nginx.conf` — round-robin upstream, proxy headers, health endpoint,
  timeouts, and public Actuator-path denial.
- `docker-compose.yml` — Nginx service, fixed internal address, port mapping,
  and healthy-app dependencies.

The Compose file is listed in both Phases 9 and 10 because it was introduced
for orchestration and then completed with the load-balancer wiring.

## Phase 11 — Metrics, Prometheus, and Grafana

**Purpose:** Observe limiter decisions and latency across app instances.

**Added:**

- `src/main/java/com/ratelimiter/service/RateLimiterMetrics.java` — allowed,
  blocked, fail-open, Redis-error, request-latency, and Redis-latency meters.
- `src/main/resources/application.yml` — Actuator exposure and latency
  histogram configuration.
- `prometheus/prometheus.yml` — scrapes all three app instances.
- `grafana/provisioning/datasources/prometheus.yml` — provisions the
  Prometheus data source.
- `grafana/provisioning/dashboards/rate-limiter.yml` — provisions the
  dashboard provider.
- `grafana/dashboards/rate-limiter-dashboard.json` — dashboard panels.
- `docker-compose.yml` — Prometheus and Grafana services, health checks,
  ports, and persistence.

As with other shared files, the application YAML and Compose file are listed
again to show their observability additions.

## Phase 12 — Load-testing support

**Purpose:** Provide reproducible request targets and commands for measuring
actual throughput and latency without claiming unmeasured results.

**Added:**

- `load-testing/generate-targets.ps1` — generates distinct API-key targets.
- `load-testing/README.md` — Vegeta rates, duration, report commands, and
  result interpretation.
- `HOW-TO-SETUP-AND-TEST.md` — expanded setup guide includes load-test
  prerequisites, commands, and cautions on interpreting achieved throughput.

No benchmark results are checked in or claimed.

## Phase 13 — Documentation and handoff

**Purpose:** Explain operation, implementation, file history, and known
verification limits to users and maintainers.

**Added:**

- `README.md` — main project overview, architecture, algorithm, APIs,
  configuration, tests, infrastructure, metrics, and current verification
  status. It was modified throughout development.
- `HOW-TO-SETUP-AND-TEST.md` — step-by-step prerequisites, configuration,
  local/Compose startup, API calls, tests, metrics, load tests, cleanup, and
  troubleshooting.
- `PROJECT-ARCHITECTURE-AND-DEVELOPMENT.md` — request lifecycle, class
  responsibilities, algorithm explanation, phase narrative, tests, and
  limitations.
- `DEVELOPMENT-PHASE-FILE-MAP.md` — this inventory.

## Quick lookup by area

| Area | Main paths |
|---|---|
| Application/build | `build.gradle`, `settings.gradle`, `gradle/`, `gradlew`, `gradlew.bat`, `src/main/java/com/ratelimiter/RateLimiterApplication.java` |
| Configuration | `src/main/java/com/ratelimiter/config/RateLimiterProperties.java`, `src/main/resources/application.yml` |
| Request enforcement | `src/main/java/com/ratelimiter/filter/RateLimitFilter.java`, `src/main/java/com/ratelimiter/service/RateLimiterService.java` |
| Bucket algorithm | `src/main/java/com/ratelimiter/service/TokenBucketCalculator.java`, `src/main/resources/lua/token_bucket.lua` |
| Redis execution | `src/main/java/com/ratelimiter/service/LuaScriptExecutor.java`, `src/main/resources/lua/` |
| Identity and keys | `src/main/java/com/ratelimiter/service/ClientIdentifierResolver.java`, `src/main/java/com/ratelimiter/util/RedisKeyGenerator.java`, `src/main/java/com/ratelimiter/util/EndpointPathNormalizer.java` |
| Business/admin APIs | `src/main/java/com/ratelimiter/controller/`, `src/main/java/com/ratelimiter/service/OrderService.java`, `SearchService.java`, `RedisAdminService.java` |
| Tests | `src/test/java/com/ratelimiter/` |
| Containers and routing | `Dockerfile`, `docker-compose.yml`, `nginx/nginx.conf` |
| Metrics/dashboard | `prometheus/`, `grafana/`, `src/main/java/com/ratelimiter/service/RateLimiterMetrics.java` |
| Usage docs | `README.md`, `HOW-TO-SETUP-AND-TEST.md`, `PROJECT-ARCHITECTURE-AND-DEVELOPMENT.md` |
