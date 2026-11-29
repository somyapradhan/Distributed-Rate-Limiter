# Resume and interview guide: distributed API rate limiter

This guide provides interview-ready answers about the project. Adapt the
first-person wording to match what you personally implemented and can explain.
Be transparent about the difference between implemented behavior, tests that
ran, and deployment or performance checks that have not yet been verified.

## 30-second project summary

> I built a Java 21 and Spring Boot API rate limiter using a Redis-backed token
> bucket. The important distributed-systems decision is that each request's
> read, refill, admission decision, token consumption, and state update happen
> in one Redis Lua script. Three stateless app instances can therefore enforce
> a shared client-and-endpoint quota behind Nginx. I also added configurable
> identity and endpoint policies, protected bucket administration, failure
> handling, metrics, Docker Compose infrastructure, and automated tests. I
> verified the application build and unit suite, and manually exercised the
> HTTP flow against local Redis; the Docker-dependent integration suite and
> throughput benchmarks still need to run in an environment with Docker.

## Why this project?

> I chose this project because rate limiting looks simple in a single process
> but becomes a distributed consistency problem as soon as the service has
> multiple instances. A local counter can make each instance independently
> correct while allowing the overall service quota to be exceeded. I wanted to
> build a concrete system where I had to reason about atomicity, time,
> contention, identity, failure modes, and operations—not just implement an
> algorithm in isolation.
>
> It also gave me an end-to-end engineering problem: define a policy, make
> decisions consistently across instances, expose useful HTTP responses,
> protect administration, observe the system, and provide a reproducible
> local deployment and test workflow.

## What problems does it solve?

> It gives API owners a way to bound request volume per client and endpoint,
> which can protect downstream services from abusive or accidental bursts and
> make quota behavior predictable. The token bucket permits a configured
> burst up to capacity while replenishing tokens at a configured rate.
>
> The distributed part is that app instances do not keep their own quota
> counters. Every instance uses Redis as the shared source of truth, and a
> Lua script makes each decision atomic. The implementation also normalizes
> endpoint paths, excludes query parameters from bucket keys, hashes client
> identities before storing them in Redis keys, and distinguishes normal
> rejections (`429`) from Redis infrastructure failures (`503` by default).

The sample order and search handlers are demonstration endpoints. They do not
implement real order persistence or search functionality.

## What alternatives did you explore before finalizing?

> I considered the main algorithmic options and selected token bucket because
> it allows short bursts up to a clear capacity while bounding the sustained
> rate. I also considered the different state-placement and atomicity choices.
> A per-instance in-memory limiter is fast but does not enforce a global quota.
> Redis `GET` followed by application-side calculation and `SET` is shared
> storage but has a race between concurrent requests. A Redis Lua script keeps
> the whole decision atomic without a distributed lock.
>
> The current implementation is intentionally a small, single-key operation:
> one request maps to one Redis key and one script call. I did not add a local
> cache because cached tokens would make global quota enforcement approximate
> unless tokens were leased and reconciled with Redis.

Other reasonable approaches and why they were not selected:

| Technique | Strength | Why this project did not use it |
|---|---|---|
| Fixed window counter | Very simple and inexpensive. | Requests can burst around a window boundary—e.g. use a full quota immediately before and after the reset. |
| Sliding-window log | Accurate request history and a smooth rolling limit. | Stores per-request timestamps and incurs more Redis memory and work, especially at high request volume. |
| Sliding-window counter | Smooths fixed-window boundaries with lower storage than a log. | It is an approximation and does not provide the same explicit burst-capacity semantics as a token bucket. |
| Leaky bucket / queue shaping | Smooths output to a steady rate and can queue work. | The API use case needs an immediate allow/reject decision rather than delayed queueing; queueing also introduces latency and queue-capacity behavior. |
| Per-instance local limiter | Very low decision latency and no Redis dependency. | Each instance has separate state, so the aggregate allowance grows with the number of instances and can change during scaling/restarts. |
| Redis commands from Java (`GET`/`SET`) | Familiar and easy to inspect. | Separate operations are not atomic as a unit; simultaneous requests can spend the same token. |
| Distributed lock around Redis operations | Can serialize clients around a critical section. | Adds lock lifecycle, lease, timeout, and failure complexity. A single-key Lua script is simpler and atomic on Redis. |
| Gateway-managed limiter | Central policy at the edge, potentially avoiding application changes. | Moves policy and state integration into gateway-specific infrastructure. It can be a good production choice, but this project focuses on demonstrating application-level shared-state enforcement. |

## What were the tradeoffs?

> The main tradeoff is consistency versus dependency and latency. Each
> rate-limited request makes a Redis call, so Redis is on the request path and
> its availability and latency matter. In return, all app instances make a
> decision against the same authoritative bucket.
>
> Token bucket is also a policy choice: it permits bursts up to capacity. That
> is useful for interactive APIs but is not equivalent to a strict rolling
> window. Whole-second discrete refill preserves sub-second remainder but
> produces stepwise token availability rather than a continuously fractional
> refill.
>
> Finally, the service defaults to fail-closed. That protects downstream
> systems from unbounded traffic when Redis is unavailable, but it can reject
> otherwise healthy requests during a Redis incident. `FAIL_OPEN` trades quota
> enforcement for availability and is explicitly observable.

More specifically:

- **Atomicity vs. Redis dependency:** Redis Lua provides a clear serialized
  decision, but request decisions depend on Redis.
- **Burst tolerance vs. smoothness:** Capacity allows bursts; leaky-bucket
  shaping would smooth them instead.
- **Discrete time vs. implementation simplicity:** Whole-second refill is easy
  to reason about and preserves fractional elapsed time, but fine-grained
  product quotas may need a different time model.
- **Security vs. convenience:** Admin operations require a separate token and
  pre-hashed client identity. This is safer than accepting raw API keys in
  query strings, but operators need a reliable way to calculate the digest.
- **Low metric cardinality vs. per-client diagnosis:** Metrics intentionally
  omit client IDs and arbitrary paths. This protects the metrics system from
  cardinality growth, but detailed per-client analysis belongs in a separate,
  access-controlled audit system if required.

## How did you test it, and what were the results?

> I used unit tests for deterministic behavior and a Testcontainers suite for
> the actual Lua/Redis behavior. Unit tests cover the token-bucket arithmetic,
> including preserving fractional elapsed time, capacity clamping, exhaustion,
> and retry-after calculations. Other tests cover endpoint matching, identity
> resolution and trusted proxy handling, Redis key hashing, filter response
> behavior, and admin authentication.
>
> The recorded Gradle test run completed with 30 tests passing and four
> Docker-dependent Redis integration tests skipped because Docker was not
> available. I also manually exercised the Lua scripts and HTTP flow against a
> local Redis server: requests were allowed until the bucket was exhausted,
> subsequent requests received 429, and admin status/reset and metrics were
> exercised. I validated Compose syntax and dashboard JSON, but did not start
> the full Compose stack or run Vegeta benchmarks in that environment. I
> therefore do not claim a throughput result or that the Docker topology has
> been runtime-verified.

Be precise if asked what the integration suite proves:

- It uses real Redis 7 through Testcontainers and does not mock Lua atomicity.
- It creates three independent Lettuce clients sharing one Redis container.
- It tests real script execution, hash persistence, TTL/refill/reset,
  independent keys, and concurrent calls against a shared key.
- It does **not** launch three Spring Boot containers or prove Nginx routing.
- The four integration tests were skipped in the last recorded run, so those
  tests still need to be executed with Docker available.

The last recorded build included `./gradlew test bootJar`. Do not describe the
skipped integration tests as passing. Do not claim the 1,500 requests/second
target was reached; it is a benchmark target, not a measured result.

## What were the major challenges?

> The most important challenge was making the algorithm correct under
> concurrency. A calculation that is correct in one JVM can still be wrong
> globally if multiple instances read the same old state. Moving the complete
> decision into one Redis Lua script made the atomicity boundary explicit.
>
> The next challenge was time. If each app uses its own clock, clock skew can
> change refill decisions. The script uses Redis `TIME`, and the saved
> refill timestamp advances by complete seconds only, preserving the
> sub-second remainder. I also had to reason carefully about the full-bucket
> case so idle time is not banked beyond capacity.
>
> Other challenges were treating infrastructure failures differently from
> quota rejections, trusting forwarded IPs only through explicitly configured
> proxies, normalizing endpoint paths consistently between rule matching and
> key creation, and documenting test limitations honestly when Docker was not
> available.

Useful concrete examples if the interviewer asks for detail:

- **Race condition:** Two requests cannot both observe and consume the same
  last token because Redis serializes each script execution.
- **Time source:** Redis server time is read inside the script, rather than
  relying on the clocks of the three JVMs.
- **Fractional time:** If a refill check occurs 2.6 seconds after the last
  whole-second boundary, two tokens-per-second policy earns two complete
  refill intervals and carries the 0.6 seconds forward.
- **HTTP semantics:** `429` means a quota decision rejected the request;
  `503` means the default fail-closed policy could not obtain a decision due
  to Redis unavailability.
- **Key hygiene:** Query strings are excluded and the identity is hashed so
  arbitrary query values and raw API keys are not embedded in Redis keys.

## How could the project be extended?

> I would extend it based on the product's actual quota and operational
> requirements rather than adding abstractions preemptively. The first
> extensions I would prioritize are request-cost policies, a production
> authentication integration, a richer policy source, and runtime validation
> of the complete multi-instance deployment.

Potential extensions:

1. **Variable request costs:** Accept a validated cost per route or operation
   (for example, expensive reports cost more than simple reads) and pass it to
   the existing atomic script. Ensure request cost never exceeds capacity.
2. **Authenticated identities:** Integrate with the actual OAuth/JWT/API-key
   authentication system and derive `USER_ID` only from a verified principal.
3. **Policy management:** Load rules from a database or configuration service,
   with versioning and safe rollout. Define whether a policy change resets,
   preserves, or clamps existing bucket state.
4. **More policies:** Add carefully specified rolling windows, tenant-level
   quotas, multiple simultaneous limits, or route groups. Multiple counters
   that must change atomically need a deliberate Redis key-slot strategy for
   Redis Cluster.
5. **Operational resilience:** Test Redis Sentinel/Cluster or a managed Redis
   service, connection-pool behavior, TLS, credentials rotation, backup and
   recovery, and explicit Redis failover behavior.
6. **Production security:** Add TLS, network restrictions, managed secrets,
   authentication/authorization for admin operations, audit trails, and
   controlled admin access. The current shared admin token is a simple local
   mechanism, not a complete enterprise identity system.
7. **Observability improvements:** Add service-level indicators and alerts,
   Redis command timeout/error breakdowns, and traces. Keep labels bounded and
   avoid client IDs or arbitrary paths as metric dimensions.
8. **Load and resilience tests:** Run Vegeta tests with measured resource
   limits, latency percentiles, Redis saturation, Redis failover, and
   app-instance restarts; record raw reports and conditions.
9. **Business integration:** Replace demo order/search services with real
   application services and decide whether rate-limit tokens are consumed
   before or after request validation and authentication.

## What could have been done better?

> The largest gap is runtime evidence for the full deployment. The unit suite
> and local Redis exercise provide useful coverage, but the Docker-dependent
> Redis tests, three-container Compose topology, live Prometheus/Grafana
> behavior, and load tests still need to be run on a host with Docker. I would
> prioritize automating those checks in CI before making a production
> readiness claim.
>
> I would also make the demo boundary even more prominent in the API
> documentation, add an actual authentication integration before recommending
> `USER_ID`, and test failure behavior under Redis failover and prolonged
> timeouts. For deployment, I would review image pinning/update policy,
> secret rotation, TLS, network isolation, resource limits, and Redis
> availability guarantees against the target environment.

Additional improvements to consider:

- Run the Redis 7 Testcontainers suite in CI and fail CI if it is skipped in
  the dedicated integration-test job.
- Add full-stack tests that start three app containers plus Nginx and verify
  a shared quota through the public entry point.
- Add property-based or randomized tests comparing the Java reference model
  to Lua for many states/timestamps, while keeping real Redis tests as the
  authority for scripting behavior.
- Validate the documented configuration surface against actual Spring
  environment binding; Compose currently forwards a subset of app settings,
  so per-endpoint overrides may require Compose changes.
- Add explicit security tests for malformed admin hashes, path edge cases,
  untrusted proxy chains, and operational endpoint exposure.
- Measure P50/P95/P99, throughput, saturation, and failure behavior before
  changing connection settings or claiming performance.
- Clarify and test how changed capacity/refill rules affect already-existing
  Redis buckets during a rolling policy deployment.

This is an engineering improvement list, not a claim that the current
implementation has already performed these tasks.

## Where will this not work, and what are the bottlenecks?

> This design is a good fit for a service that can make one Redis call per
> rate-limited request and needs a globally shared quota. It is not a good fit
> when Redis is unavailable and the product requires both strict global
> enforcement and uninterrupted request acceptance: those goals conflict.
> Fail-closed preserves enforcement at the cost of availability; fail-open
> preserves availability at the cost of enforcement.
>
> The main throughput bottlenecks are the Redis round trip and Redis script
> execution. A hot client/endpoint key is necessarily serialized because all
> decisions for that bucket must update the same state. At very high rates,
> network latency, Redis CPU, connection behavior, and hot-key concentration
> will matter more than the small Java orchestration layer.

Important boundaries and bottlenecks:

- **Redis is on the synchronous path.** A slow/unreachable Redis adds latency
  or produces 503 under the default policy.
- **Hot buckets serialize.** A single very busy client hitting one endpoint
  concentrates script execution on one Redis key. This is inherent in strict
  shared accounting for that bucket.
- **One script per checked request.** This avoids extra round trips but still
  has network and Redis execution cost. Pipelining/batching is not a drop-in
  optimization for an HTTP request that needs its decision immediately.
- **Discrete refill is not an exact rolling-window quota.** It supports
  burst-and-refill semantics, not an exact maximum over every arbitrary
  trailing interval.
- **Identity quality limits quota quality.** If clients can freely choose API
  keys or IP identity is obscured by untrusted proxy configuration, they can
  evade or distort per-client quotas. Rate limiting does not authenticate
  users.
- **Process-local assumptions do not extend across regions.** Separate Redis
  primaries or asynchronously replicated regions can make independent or
  stale decisions unless a global consistency architecture is designed.
- **A default rule can create many keys.** Arbitrary paths may produce many
  distinct buckets. The path is normalized and query parameters are removed,
  but route templates/allowlists may be preferable for an API with
  attacker-controlled path segments.
- **Redis memory and expiry matter.** TTL limits idle-key retention, but
  high client/path cardinality can still produce substantial active state.
- **Fail-open can overload downstream systems.** It should be a deliberate
  business decision with alerting, not a generic way to mask Redis incidents.

## Will it scale? How does it scale, and how would you scale it further?

> It scales horizontally at the application tier because the app instances are
> stateless with respect to bucket decisions. Adding instances increases HTTP
> handling capacity without splitting quota state; they all execute the same
> Redis script against the shared Redis service. Nginx distributes requests,
> while Redis provides global state for each bucket.
>
> That does not mean throughput is unlimited. Redis and the network are the
> shared decision-path resources, and a hot bucket remains serialized. The
> project defines 1,500 requests/second as a benchmark target, but no benchmark
> was run, so I would not claim that result. I would measure first, identify
> whether app CPU, Redis CPU, network latency, or hot keys dominate, and scale
> the constrained part.

Scaling sequence:

1. **Measure the baseline.** Run the provided Vegeta rates, capture actual
   achieved throughput, status codes, error rate, p50/p95/p99/max latency, app
   and Redis resource usage, and the test environment.
2. **Scale stateless app replicas.** Increase app instances behind a production
   load balancer, while ensuring all point to the same Redis authority and
   preserve trusted-proxy configuration.
3. **Tune Redis and clients from evidence.** Review Redis CPU/network capacity,
   Lettuce connection behavior, timeouts, command latency, and service
   resources. Do not tune from assumptions alone.
4. **Partition keys with Redis Cluster where needed.** The current decision
   script uses one bucket key per request. The client digest in Redis hash
   braces places that client's keys in the same Redis Cluster slot, which is
   compatible with a one-key script. Validate cluster script routing and
   operational behavior before deployment. Hot keys cannot be split across
   shards without changing the quota semantics.
5. **Use hierarchy or local leases only if the product accepts their
   semantics.** A tenant-wide quota plus a per-route quota may require multiple
   keys and, in Redis Cluster, all keys participating in one atomic script
   must share a slot. Local token leases can reduce Redis calls, but change
   strict global accounting and need a carefully proven allocation/recovery
   model.
6. **Treat multi-region as a distinct design problem.** A single global quota
   across independent regional Redis clusters needs coordination or an
   explicitly approximate allocation model. Do not assume asynchronous
   replication preserves strict global limits.

**Interview-safe conclusion:** “The architecture supports horizontal scaling
of stateless application instances, but the shared Redis decision path and
hot-key serialization bound throughput. I have not measured the 1,500
requests/second target yet, so I would present it as a target and validate it
with reproducible load and failure tests.”

## Quick interviewer follow-ups

**Why Redis time inside Lua?**

> All app instances use Redis server time for refill calculations, so JVM
> clock skew does not produce different elapsed-time calculations for the same
> shared bucket.

**Why hash the client identity?**

> It avoids placing the raw API key in Redis key names and provides a stable
> fixed-size key component. Hashing is not authentication or encryption, so
> the original credential still needs secure transport and handling.

**Why does a Redis error not return 429?**

> A 429 means Redis successfully evaluated the policy and rejected the quota.
> A Redis failure means the service has no decision. We return 503 by default
> so clients and operators can distinguish infrastructure failure from
> throttling.

**What does the project prove today?**

> It demonstrates the implementation and has passing unit tests plus manual
> local Redis/HTTP checks. The recorded test run skipped the four
> Docker-dependent integration tests, and the full Compose deployment and
> load target still need runtime verification. I do not claim production
> readiness or a throughput number without that evidence.

## Related project documents

- [`README.md`](README.md) — concise overview and configuration reference.
- [`HOW-TO-SETUP-AND-TEST.md`](HOW-TO-SETUP-AND-TEST.md) — setup and test
  commands.
- [`PROJECT-ARCHITECTURE-AND-DEVELOPMENT.md`](PROJECT-ARCHITECTURE-AND-DEVELOPMENT.md)
  — source/class walkthrough and development-phase narrative.
- [`DEVELOPMENT-PHASE-FILE-MAP.md`](DEVELOPMENT-PHASE-FILE-MAP.md) — files
  assigned to each logical phase.
