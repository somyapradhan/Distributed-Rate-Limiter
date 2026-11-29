# Truthful three-day commit and validation plan

This plan is for committing the current project honestly and then doing
additional, real engineering and verification work over three calendar days.
It is **not** a method for making already-completed work appear to have been
authored on different dates.

GitHub displays commit timestamps. Do not backdate commits, rewrite author or
committer dates, or split the existing work into commits dated on days when
that work did not happen. The current application, infrastructure, and
documentation are already present in the worktree; the first commit should
represent that current state on its actual commit date. Later commits should
contain meaningful work actually performed on those later days.

The suggested dates below use the request date as Day 1: **October 31,
2026**, followed by November 1 and November 2, 2026. If you start later, shift
the schedule. If you cannot complete a day's validation, do not claim that it
passed; update the plan and commit only what was genuinely done.

## Before starting

Inspect the worktree so no personal or unrelated files are accidentally
included:

```sh
git status --short
git diff -- README.md
git diff --check
```

Review `.env` and other local configuration before staging. Never commit
`.env`, credentials, generated test results containing secrets, or unrelated
changes. The example file `.env` is intended to be committed.

Use your configured author identity. Do not alter timestamps to simulate a
different development history.

## Day 1 — Commit the current implemented baseline

**Date:** October 31, 2026 (or the actual date you perform this work)

**Work:** Review the existing source, tests, scripts, Compose files, and
documentation. Run the checks available on your machine, and record any
Docker-dependent tests that skip or cannot run. Commit the current project
state as it exists; don't describe skipped tests as passed.

One truthful baseline commit is preferable to manufacturing separate
historical commits for work already completed:

```sh
git add \
  .dockerignore .env .gitignore \
  Dockerfile build.gradle settings.gradle gradle gradlew gradlew.bat \
  docker-compose.yml nginx prometheus grafana load-testing \
  src README.md HOW-TO-SETUP-AND-TEST.md \
  PROJECT-ARCHITECTURE-AND-DEVELOPMENT.md \
  DEVELOPMENT-PHASE-FILE-MAP.md \
  RESUME-INTERVIEW-GUIDE.md
git diff --cached --check
git diff --cached --stat
git commit -m "feat: add Redis-backed distributed API rate limiter"
```

Before running `git add`, confirm the named paths contain only project files
you intend to commit. If any path has unrelated modifications, stage specific
files instead. Never use `git add .` or `git add -A` without reviewing the
entire status and staged diff.

Run the available local checks and preserve their actual output:

```sh
./gradlew test bootJar
docker compose config --quiet
```

If Docker is unavailable, state that in your notes; Compose parsing does not
prove that containers start, and skipped Testcontainers tests are not passing
integration tests.

**Suggested commit message:** `feat: add Redis-backed distributed API rate limiter`

This commit captures the baseline that exists now. It does not imply the
implementation was created on later dates.

## Day 2 — Add repeatable CI and execute Redis tests

**Date:** November 1, 2026 (or the actual date you perform this work)

**Work to do:** Add a GitHub Actions workflow that builds the project and runs
the Redis Testcontainers integration suite on a runner with Docker available.
Check the current repository workflows first so you extend rather than
duplicate existing CI. Configure the integration job so it cannot silently
pass because all Docker-dependent tests were skipped. Run the workflow (or
equivalent local Docker-backed test command), fix any failures, and record the
actual result.

**Expected new/modified files, only if actually created:**

- `.github/workflows/ci.yml` (or the existing workflow file you update).
- Relevant Gradle test configuration, but only if needed to ensure the
  integration job reports skipped tests as a failure.
- `README.md` or `PROJECT-ARCHITECTURE-AND-DEVELOPMENT.md` only if you update
  the documented verification status with real results.

Example commit after the workflow exists and has been run:

```sh
git add .github/workflows/ci.yml build.gradle README.md
git diff --cached --check
git diff --cached
git commit -m "ci: run Redis integration tests with Docker"
```

Adjust the staged paths to match the actual change. Do not use this message
unless the workflow was added and the tests were genuinely run. If Docker is
not available, do not claim Redis integration success; either complete a
different substantive task or defer this commit.

**Suggested commit message:** `ci: run Redis integration tests with Docker`

## Day 3 — Validate the multi-instance deployment and record evidence

**Date:** November 2, 2026 (or the actual date you perform this work)

**Work to do:** Start the full Compose stack with local secrets, confirm
service health, exercise the same API key through Nginx until the shared quota
returns 429, and verify Prometheus target health and the Grafana dashboard.
If Vegeta is installed and resources permit, run the documented rates and
preserve the actual reports. Record host/container limits and distinguish
achieved throughput from configured attack rate.

Useful checks:

```sh
docker compose up --build -d
docker compose ps
curl -i http://localhost:8090/healthz
curl -i -H 'X-API-Key: shared-client-check' \
  -H 'Content-Type: application/json' \
  --data '{"item":"book","quantity":1}' \
  http://localhost:8090/api/orders
```

Complete the multi-request quota check and inspect:

- `http://localhost:9090/targets` — all three scrape targets should be up.
- `http://localhost:3000` — sign in with the locally configured Grafana
  credentials and confirm the provisioned dashboard loads.
- `docker compose logs --tail=100 app1 app2 app3 nginx redis` — investigate
  unhealthy services or request errors.

If Docker cannot be used, do not write that Compose, load balancing, metrics
collection, or dashboards were verified. You can instead add a substantive
automated test or improve CI, and use a commit message that describes that
actual change.

**Expected modified files, only if backed by actual observations:**

- `README.md` — replace pending verification statements with the real
  Compose/integration results.
- `HOW-TO-SETUP-AND-TEST.md` — clarify steps if execution exposed a real
  documentation issue.
- A benchmark report under a deliberate results directory, only if a real
  Vegeta run was completed and the report contains the environment and
  measurements. Do not add fabricated or estimated results.

Example commit after successful deployment verification:

```sh
git add README.md HOW-TO-SETUP-AND-TEST.md
git diff --cached --check
git diff --cached
git commit -m "docs: record verified multi-instance deployment"
```

If a benchmark was actually run and recorded, use a separate, accurately
scoped commit, for example:

```text
perf: record measured Vegeta benchmark results
```

Do not use the example message unless the measurements are real and
reproducible. If deployment could not be verified, a suitable truthful
alternative might be `test: add Compose smoke-test coverage`—but only after
that test was actually implemented.

## Push the real commits

Review dates, messages, and contents locally:

```sh
git --no-pager log --date=short --format='%h %ad %s' -10
git status --short
```

Push the branch you are working on without rewriting remote history:

```sh
git push -u origin <your-branch>
```

Replace `<your-branch>` with the actual branch name. Do not force-push to
change dates or make the history appear older. If using a pull request, explain
that Day 1 is the existing implementation baseline and later commits cover
new CI/verification work.

## If you need a commit sequence today

If the goal is to make the current project reviewable now, commit it now. You
can create multiple well-scoped commits for genuinely separable changes, but
they will truthfully show the actual commit date. A clear same-day history is
better than a misleading multi-day history. The earlier
[`DEVELOPMENT-PHASE-FILE-MAP.md`](DEVELOPMENT-PHASE-FILE-MAP.md) describes the
logical implementation phases without claiming separate historical commits.
