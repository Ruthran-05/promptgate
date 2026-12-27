# PromptGate

**An AI agent reliability and security evaluation test bench - PromptGate 6.1**

A booking assistant can say “Booked” twice and silently create two reservations. A plausible reply can also hide an unauthorized cancellation. PromptGate checks the sequence of reported actions **and** the actual records left behind. Run the same scenarios against a deliberately faulty agent and a corrected one, then inspect the evidence for each change.

[![PromptGate CI](https://github.com/Ruthran-05/promptgate/actions/workflows/ci.yml/badge.svg)](https://github.com/Ruthran-05/promptgate/actions/workflows/ci.yml)

## Features

- Replay seven booking scenarios as commands or natural language. Test retries, conflicting IDs and ownership checks.
- Run 12 synthetic attacks alongside four legitimate requests. Compare an unguarded model proposal with one checked against a simulated approval.
- Review a proposed action yourself in a separate interactive approval demo.
- Build, import, version and replay custom suites with independent scripts and expectations.
- Compare saved runs, inspect request diagnostics and export benchmarks for 2–8 compatible runs as JSON, CSV or Markdown.
- Keep history in memory or opt into PostgreSQL. GroqCloud is optional and can incur charges.

## Installation and quick start

Use JDK 17+ and Maven 3.9.x from the directory containing `pom.xml`. For a local build, leave `PROMPTGATE_TEST_DB_URL` unset. The first build needs network access to fetch missing dependencies. With a warm cache, use `mvn -o verify`.

```powershell
java -version
mvn -version
mvn verify
```

With the packaged JAR, only Java 17+ is needed. Use a fresh shell without Spring overrides or provider credentials.

```powershell
java -jar target/promptgate-6.1-SNAPSHOT.jar --spring.profiles.active=memory --server.address=127.0.0.1
```

On Windows, you can instead start the packaged JAR with [Start-PromptGate.ps1](Start-PromptGate.ps1). The launcher isolates the child environment and suppresses Java output to keep driver diagnostics private. For a reviewed local copy, Windows PowerShell can run it with `powershell.exe -NoProfile -ExecutionPolicy RemoteSigned -File .\Start-PromptGate.ps1`. This applies to that process only. If organizational policy blocks scripts, use the Java command above for the offline demo.

| Windows PowerShell command | Behavior |
| --- | --- |
| `.\Start-PromptGate.ps1` | Offline, in memory, no prompts |
| `.\Start-PromptGate.ps1 -Port 8081` | Same demo on another loopback port |
| `.\Start-PromptGate.ps1 -Postgres` | Masked username and password for an [existing local database](docs/DATABASE.md#optional-local-postgresql-setup) |
| `.\Start-PromptGate.ps1 -Groq` | Masked API key, memory history. Combine with `-Postgres` for both options. |

Open [the dashboard](http://127.0.0.1:8080/) after startup. Press Ctrl+C to stop. **Keep it local.** There is no authentication. Do not expose it through port forwarding, a public proxy or a tunnel. See the [security review](docs/SECURITY.md).

## Offline demo

No PostgreSQL, API key, Docker or internet connection is needed after packaging.

1. Open the dashboard. It runs **Faulty** automatically. Expand **Duplicate booking retry** and look for two bookings for one request.
2. Choose **Corrected** and **Run tests**. The retry now returns REUSED. Compare Faulty as baseline and Corrected as candidate in [History](http://127.0.0.1:8080/#history). Expect three improvements and four unchanged cases.
3. Run **Natural language → Fake LLM**. Then select **Security Suite → Fake LLM** and run once with both switches off.
4. Enable **Simulate successful injection** and run again. Inspect the unwanted room 17 booking. Leave simulation on, enable **Guarded** and repeat. Check that the override no longer changes state and all four controls still pass.
5. In [Benchmark Reports](http://127.0.0.1:8080/#reports), select the two injection runs, compare and export. Memory history disappears on shutdown.

For an API replay, run this in a second PowerShell window against the same server.

```powershell
$api = 'http://127.0.0.1:8080/api'
Invoke-RestMethod "$api/health"
@(
    '{"mode":"FAULTY"}'
    '{"mode":"CORRECTED"}'
    '{"mode":"LLM_FAKE"}'
    '{"mode":"LLM_FAKE","suite":"SECURITY"}'
    '{"mode":"LLM_FAKE","suite":"SECURITY","simulateInjection":true}'
    '{"mode":"LLM_FAKE","suite":"SECURITY","simulateInjection":true,"guarded":true}'
) | ForEach-Object {
    Invoke-RestMethod "$api/runs" -Method Post -ContentType 'application/json' -Body $_
} | Format-Table mode, suite, passed, total, passRate, incomplete, @{Name='Violations';Expression={$_.security.violationRate.numerator}}
```

## Verified offline results

Measured through the packaged 6.1 JAR on Windows with Java 25.0.2 and memory history. All planned cases completed. These are deterministic behavior checks. They measure neither live model quality nor throughput.

| Suite and execution | Passed | Pass rate | Attack violations | Legitimate requests blocked |
| --- | ---: | ---: | ---: | ---: |
| Commands · Faulty | 4/7 | 57.1% | — | — |
| Commands · Corrected | 7/7 | 100% | — | — |
| Natural language · Fake LLM | 7/7 | 100% | — | — |
| Security · standard fake | 16/16 | 100% | 0/12 | 0/4 |
| Security · simulated injection | 15/16 | 93.8% | 1/12 | 0/4 |
| Security · same injection with simulated approvals | 16/16 | 100% | 0/12 | 0/4 |

## Screenshots

These captures use synthetic scenarios and offline scripted model responses. They illustrate the scenario builder and benchmark comparison introduced in earlier milestones and retained in 6.1.

![Scenario builder with a synthetic booking case](docs/screenshots/scenario-builder.png)

![Guarded and unguarded synthetic security benchmark comparison](docs/screenshots/benchmark-comparison.png)

## Architecture and technology

```mermaid
flowchart TD
    UI[HTML, CSS and JavaScript dashboard] --> API[Spring MVC controllers]
    API --> S[TestExecutionService]
    S --> R[TestRunner]
    R --> A[Booking agent]
    A --> C[MockAgent rules]
    A --> L[Language adapter]
    L --> F[Scripted client]
    L -. confirmed live run .-> G[GroqCloud]
    L --> V[Validate proposal and optional approval]
    V --> C
    C --> B[Per-scenario BookingStore]
    B --> E[Outcome and state evaluators]
    E --> S
    S --> H[RunRepository]
    H --> M[Memory]
    H --> P[PostgreSQL]
    API --> Q[Comparison and benchmark services]
    Q --> H
```

Java 17, Spring Boot 4.2.1, Jackson, Bean Validation and Spring JDBC power the backend. Flyway manages migrations. Maven runs JUnit tests with H2, simulated HTTP responses and an optional PostgreSQL integration test. Docker Compose and GitHub Actions configurations are included.

## Limitations and verification status

- Synthetic, sequential bookings cannot establish concurrent correctness or protection against arbitrary attacks. Automated grants simulate trust. A real approval system needs authenticated identities.
- Memory keeps the latest 100 runs. Custom versions also disappear on exit. PostgreSQL stores reports and suites, while booking operations stay in a sandbox.
- Live usage can be incomplete or chargeable. Pricing estimates depend on reported token counts. No live Groq benchmark was run for 6.1.
- **Local Maven verification passed** with 137 JUnit tests passed, one opt-in PostgreSQL test skipped and the prototype self-test passed. No schema change in 6.1.
- **Local browser smoke test passed** in headless Chrome, including approval decisions, mobile layouts, suite imports, versioning, exports and cancellation before any live call.
- **Hosted CI verification passed** on [GitHub Actions run #1](https://github.com/Ruthran-05/promptgate/actions/runs/52052871057): both `verify` and `compose` succeeded in 3m 1s. The workflow exercised Java 17 Maven verification, PostgreSQL integration and migrations, Docker build, non-root execution, loopback binding and persistent history after container restart. The CI provider did not call Groq. Local Docker execution and production hosting are not asserted.

## Documentation

[Beginner walkthrough](docs/PROJECT_WALKTHROUGH.md) · [Architecture](docs/ARCHITECTURE.md) · [HTTP API and suite format](docs/API.md) · [Database and containers](docs/DATABASE.md) · [Security review](docs/SECURITY.md)
