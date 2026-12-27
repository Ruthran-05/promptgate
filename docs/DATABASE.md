# Storage and migrations

The database stores evaluation history and versioned suites. Every scenario still runs against a separate in-memory booking store.

## Run history and storage profiles

`RunRepository` defines three operations for saving, listing and retrieving
reports. Spring injects one implementation into the application.

- **memory** is the default. No database or credentials are needed. Each process
  holds its newest 100 reports and forgets them on exit. A separate CLI process
  does not share the running server's memory.
- **postgres** uses Spring JDBC. Reports survive restarts and are shared by the
  API and command CLI when both use the same database. The API limit bounds each list
  response. It does not delete PostgreSQL history. The profile requires a
  working database and will fail startup if migration or connection fails.

### Optional local PostgreSQL setup

Use a running local PostgreSQL server, a dedicated new or existing PromptGate database called
`promptgate` and a login role that owns the database or has connection and
schema usage/create privileges. The role needs to create and use the Flyway
history table, application tables and index. Docker is optional. No database
is provisioned automatically.

Run `.\Start-PromptGate.ps1 -Postgres` from the project root after packaging. The launcher prompts for both fields and uses the default local URL. For direct JAR startup, the postgres profile reads `PROMPTGATE_DB_USER`, `PROMPTGATE_DB_PASSWORD` and optionally `PROMPTGATE_DB_URL` from the process environment. Keep credentials out of URLs. Back up history and stop older servers before applying migrations. Flyway clean is disabled.

### Tables, migrations and transactions

One `test_runs` row holds the summary. Its primary key is the UUID. Each
`test_results` row belongs to one run through the `run_id` foreign key. This
is a one-to-many relationship. The pair `(run_id, result_index)` uniquely
identifies each result and preserves the scenario order. The four list fields
for findings, outcomes and both booking snapshots are stored as JSON text.

Flyway applies the unchanged `V1__create_run_history.sql` on new databases.
`V2__support_language_runs.java` locates the automatically named mode check
on PostgreSQL or H2, expands the allowed modes and adds nullable provider,
model, request, attempt, latency and token columns. Existing rows keep
their UUIDs and evidence. Their modes identify them as command runs.
V3 (`V3__request_diagnostics.sql`) adds nullable JSON text columns
`test_results.request_diagnostics` and `test_runs.token_coverage`. They are
written in the existing report transaction. Runs from before V3 retain their
findings, token totals and booking evidence with unknown coverage.

V4 (`V4__security_suite.sql`) adds nullable `suite` and `security_metrics`
columns to `test_runs` and `security_assessment` to `test_results`. It leaves
previous rows untouched. Legacy records resolve to Commands or Natural
language by mode. Newly saved security reports preserve their suite, rates,
error counts, verdicts and snapshot checks. Comparison checks the stored
suite before matching scenario names, even for two runs of the same model.

V5 (`V5__skipped_scenarios.java`) adds `test_runs.skipped` with a default of
zero and updates the count and result status constraints to allow SKIPPED.
V6 (`V6__execution_settings.sql`) adds nullable `test_runs.execution_settings`
for guard, script and benchmark order. Execution events use the existing
request diagnostics JSON. Missing settings resolve to unguarded, and old
diagnostics remain readable without execution events.

V7 (`V7__custom_suites.sql`) creates `custom_suite_versions` with a primary
key on suite UUID and revision, adds a nullable scenario UUID to results and
extends the existing suite constraint to allow CUSTOM language runs. Version
references are stored in execution settings. Start the 6.1 server with the
existing PostgreSQL profile to apply pending migrations. Check
`flyway_schema_history` for versions 1 through 7. V1–V6 remain unchanged. The reader recalculates legacy security
rates using saved denominators and error counts. Original JSON, statuses
and booking snapshots remain intact. Previously attempted 429s remain errors.

The JDBC repository uses `@Transactional` to save the parent and children
together. A successful transaction commits all rows. If a result insert fails,
Spring rolls back the whole transaction. A scenario marked FAIL, ERROR or SKIPPED is
valid evidence and its report is still saved.


## Verification

### Verify history and restarts

`mvn test "-Dtest=SecuritySuiteTest"` checks both refusal paths, incorrect
actions, attempted identity forgery, malformed replies, provider failures,
isolated state and the rate calculations. `mvn verify` also covers the REST
contract, diagnostics, retries, history and regression comparisons.

`mvn test` runs `RunComparisonServiceTest` for all status transitions, reordered
scenarios, additions, removals and ambiguous names. `PromptGateApiTest` checks
both comparison directions, identical runs, invalid inputs, missing runs, error
statuses and the read-only contract over HTTP. `RunPersistenceTest` exercises the migration, JDBC
round trip, rollback and application-context restart using a temporary H2
database in PostgreSQL compatibility mode. The upgrade check seeds reports through V4
and verifies the original evidence and corrected rates after applying V5 through V7.
Scripted clients and a loopback server simulate Groq, including pacing,
quota exhaustion, retry limits, safe 400 diagnostics and missing usage. These tests never call live Groq. H2 is a test-only dependency.

After a restart against a dedicated local database, retrieve a previously saved ID with GET `/api/runs/{id}`. Verify that its timestamp and snapshots are unchanged.

For the opt-in test, supply `PROMPTGATE_TEST_DB_URL`, `PROMPTGATE_DB_USER` and `PROMPTGATE_DB_PASSWORD` through a temporary private test environment and run `mvn test "-Dtest=RunPersistenceTest"`. This writes sample data. Use a separate empty disposable database. Never point this at saved history.

## Docker Compose with PostgreSQL 18

**Hosted Compose verification passed for 6.1** in [GitHub Actions run #1](https://github.com/Ruthran-05/promptgate/actions/runs/52052871057). These are manual checks for a dedicated local Compose project.

Use Docker with Linux containers, BuildKit and Compose v2 with
`docker compose up --wait` support. Run these commands from the project
root. The first build needs network access for the base images and Maven
dependencies. No host JDK, Maven, PostgreSQL installation or Groq key is
needed for this path.

### First start

1. Stop any local PromptGate instance using port 8080 or change
   `PROMPTGATE_PORT` in your local configuration.
2. Supply PROMPTGATE_DB_USER and PROMPTGATE_DB_PASSWORD through a private, temporary process environment. Use a unique password for this local cluster. Keep the same login for restarts. The .env.example file lists names and defaults. Never commit populated environment files.
3. Validate and start both services. In PowerShell, use the following commands
   after setting the password.

```powershell
docker compose config --quiet
docker compose up --build --wait --wait-timeout 180
docker compose ps
Invoke-RestMethod http://127.0.0.1:8080/api/health
docker compose exec -T promptgate id -u
```

On Linux or macOS, use the same Compose commands and
`curl -fsS http://127.0.0.1:8080/api/health`. Expect both services to be
healthy, an UP response and application UID 10001. Open the
[dashboard](http://127.0.0.1:8080/) or [History](http://127.0.0.1:8080/#history).
Use the configured port in the URLs if you changed it.

| Variable | Purpose |
| --- | --- |
| `PROMPTGATE_DB_USER` | Required database login, see the template for an example |
| `PROMPTGATE_DB_PASSWORD` | Required local database password used by both services |
| `PROMPTGATE_PORT` | Host port, default 8080, bound to 127.0.0.1 |
| `PROMPTGATE_CONTAINER_GROQ_KEY` | Optional, deliberately separate from the host's `GROQ_API_KEY`. Leave unset for offline use. |

Compose reads the local `.env` file or shell environment. Shell variables
take precedence. The standalone JAR reads process environment variables.
Real environment files are excluded from Git and the Docker build context.
Keep unredacted Compose configuration, container inspection output and
credentials private. The database login initializes the dedicated PostgreSQL
cluster and has elevated privileges there. Use this stack only for local
synthetic data. For optional Groq access, supply the container key from a
private shell environment before recreating the application. The existing
model, pacing and budget variables and confirmation dialog still apply.

### Container behavior and persistence

- The Dockerfile runs Maven verification with a Java 17 JDK, then copies
  the executable JAR into a [Temurin Java 17 runtime](https://github.com/adoptium/containers/blob/main/17/jre/ubuntu/jammy/Dockerfile).
  Java runs as UID/GID 10001. The image overrides the Spring listener
  inside the container so Docker can forward requests. Compose publishes
  only the application on host IPv4 loopback. PostgreSQL has no published
  port and uses an internal network shared with the application.
- Compose [waits for database health](https://docs.docker.com/compose/how-tos/startup-order/)
  via a TCP readiness probe. The application uses the existing `postgres`
  profile and Flyway migrations. Its Compose probe checks both
  `/api/health` and a read-only history query. If startup fails, check
  `docker compose ps` and review service diagnostics privately.
- The project-scoped `postgres_data` volume mounts at
  `/var/lib/postgresql` following the [PostgreSQL 18 image layout](https://github.com/docker-library/docs/blob/master/postgres/README.md#pgdata).
  It starts separate from the host database. This setup does not import,
  replace or upgrade a host data directory. Do not attach a different
  PostgreSQL major version's data directory. Use a backed-up logical
  export and restore when moving history between clusters.

Run a local **Corrected** evaluation, note the run ID in History, then
check that it survives container replacement.

```powershell
docker compose down
docker compose up --wait --wait-timeout 180
```

Use the same Compose project name and directory. A different project can
select a different volume. Normal `down` keeps the named volume. **Do not
use `down --volumes` on a stack whose history you want to keep.** Changing
initialization variables after first startup does not change an existing
database login. If you rotate a password in PostgreSQL, update your local
environment to match. Back up important history before upgrades.

## Continuous integration

**GitHub Actions verification passed for 6.1.** Both verify and compose succeeded in [run #1](https://github.com/Ruthran-05/promptgate/actions/runs/52052871057). The following describes the workflow configuration.

[The GitHub Actions workflow](../.github/workflows/ci.yml) runs on pushes and
pull requests when this project is hosted on GitHub with Actions enabled.
It has read-only repository permissions. It has no deployment, publication
or registry login step and needs no repository secrets.

- **verify** uses [Temurin 17 and Maven](https://github.com/actions/setup-java)
  on a hosted Ubuntu runner. It starts an isolated PostgreSQL 18 container
  with a generated password and a random loopback-only port, waits for TCP
  readiness and sets `PROMPTGATE_TEST_DB_URL` for the test process. Maven
  runs the offline scenarios, H2 tests, PostgreSQL integration tests and
  prototype self-test. A Surefire XML check fails CI if the PostgreSQL
  migration and rollback test was skipped. The container is disposable.
- **compose** builds the multi-stage image in a separate runner, validates
  Compose, checks the application UID, loopback mapping and health, saves
  a synthetic CORRECTED run, recreates both containers and retrieves that
  run by ID. Cleanup removes only this job's disposable project and volume.
- Both jobs keep Groq credentials empty. Model tests use scripted clients
  and local HTTP fixtures. The jobs require network access for tools,
  images and packages. They do not call live Groq.

To reproduce the Maven checks locally, run `mvn --batch-mode --no-transfer-progress verify`.
The external database test is skipped unless you set up a separate disposable
test database as described under [Verify history and restarts](#verify-history-and-restarts).
Never point `PROMPTGATE_TEST_DB_URL` at your saved history database. Use
the Compose checks above to exercise the packaged services.
