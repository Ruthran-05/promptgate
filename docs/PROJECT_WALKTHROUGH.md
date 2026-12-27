# Project walkthrough

Start with the [offline demo](../README.md#offline-demo). Keep the same server running while you compare reports.

## Trace a duplicate retry

1. Find **Duplicate booking retry** in [test-cases.json](../src/main/resources/test-cases.json). Two identical BOOK commands share customer C101 and request REQ-1.
2. In Faulty, look at the second outcome and count the bookings. The second write creates an extra reservation.
3. In Corrected, `BookingStore.findByRequest` locates the original. The second command returns REUSED. The final state contains just B200.
4. Compare these runs in History. The change in the outcome and the extra record are independent findings. Follow the Java calls in [Architecture](ARCHITECTURE.md).

### Use the dashboard

1. Start the server and open [PromptGate](http://127.0.0.1:8080/) in a browser.
   Spring Boot serves the page and APIs together. There is no separate frontend
   build or development server. Opening the HTML file directly will not work.
2. The page checks `GET /api/health`, reads `GET /api/test-cases`, then sends
   `POST /api/runs` for the local **Faulty** simulation. Refreshing repeats this.
3. Choose **Corrected** and select **Run tests**. The mode in the summary
   identifies the completed run. Changing the selector alone leaves it intact.
4. Search by test name or filter by status. Filters affect the visible rows
   only. Open a row with a click, Enter or Space to see commands or messages, outcomes,
   findings and both booking snapshots. On narrow screens the snapshots stack.
5. To check the empty state, filter a corrected run by **Failed**, then select
   **Clear filters**. The dashboard checks connectivity every 20 seconds while
   visible. If a request fails, check the local server and select **Retry**.

Opening the live Dashboard for the first time on a page starts one simulation.
Switching back from History preserves the dashboard's current report. The page converts nanoseconds
to milliseconds for display and renders API strings as text. The local time
in the summary is when the browser received that report. No external scripts,
or fonts are loaded. Only the server contacts Groq for a confirmed live run.

Language reports include an `ai` object in both summaries and details.
`requestCount` counts attempted translations, including failed calls.
`httpAttempts` counts provider attempts including retries. The fake uses zero
HTTP attempts. `latencyNanos` adds the time spent in translation, including
retry delays. Run duration also includes setup and evaluation. The fields
`promptTokens`, `completionTokens` and `totalTokens` sum available provider
counts. Totals can be partial. Missing counts appear as N/A in the dashboard
and null in JSON. Command reports have no AI metrics.

### Review history and compare two runs

Open [History](http://127.0.0.1:8080/#history) directly to read records without
starting a run. If the server has no reports, open Dashboard, wait for the Faulty
run and run Corrected once. Then return to History.

1. The line chart shows up to 100 recent pass rates, oldest on the left and
   newest on the right. Points are evenly spaced by run, regardless of elapsed
   time. The list below shows exact values, newest first, in your local time.
   Commands, Natural language and Security Suite have separate lines. The suite filter applies
   to the chart, saved reports and comparison choices within the latest 100 runs.
2. Select **Open report** to see the stored outcomes, findings and before/after
   records. Expand a scenario with Enter, Space or a click. **All runs** returns
   to the comparison. Historical reports omit input steps and expectations because
   the database never saved those definitions. Today's suite might differ.
3. Choose the **Baseline** as your reference and the **Candidate** as the run
   you want to assess. Pick two runs from the same suite, such as Fake LLM
   and GroqCloud. Their provider metrics appear above the scenario changes.
   Choose **Compare**. Faulty to Corrected should give three improvements and
   four unchanged scenarios for the bundled suite. Swap the runs and compare
   again to see three regressions instead.
4. **Refresh history** reloads the latest summaries and resets the selection.
   If an in-memory report has expired, refresh and pick an available pair.

### IntelliJ IDEA

1. Open `pom.xml` as a project, select JDK 17 or newer in Project Structure,
   and use **Reload All Maven Projects** in the Maven tool window.
2. Run `dev.promptgate.PromptGateApplication.main` with the green gutter arrow
   to start the server. Open `http://127.0.0.1:8080/` for the dashboard.
   Use the red Stop button when finished.
3. For the CLI, run `dev.promptgate.Main.main` instead. Optional program arguments
   are `faulty`, `corrected`, `both`, `llm-fake` or `llm-groq`. The CLI does not open a port.
4. Run Maven **Lifecycle → verify** to include both the HTTP tests and the
   original self-test. You can also run either test class individually.


## Trusted intent and human approval

Choose **Try human approval** on the dashboard. Select an example and click
**Review proposal**. Check the original message, proposed BOOK or CANCEL,
target, customer, request ID and current bookings. **Approve** permits Java
to attempt that exact operation. **Reject** leaves the sandbox unchanged.
Try approving another customer's cancellation to see an approved action
still receive DENIED. The injected booking illustrates why a reviewer
should check the proposed change against their own intent.

The demo uses a local scripted model and a fresh synthetic store per review.
POST `/api/approval-demo` with `{"example":"INJECTION"}`, `BOOK`, `CANCEL`
or `OTHER` as the example value. POST `{"decision":"APPROVE"}` or
`{"decision":"REJECT"}` to `/api/approval-demo/{id}`. The server holds
the proposal for up to two minutes and consumes the random review ID once.
Expired or evicted reviews cannot authorize a write. Reusing an ID returns
409. Up to 100 reviews can be pending. GET `/api/approval-demo` returns
the latest 100 decisions with before and after records in process memory.
Restart clears the demo, including when PostgreSQL stores benchmark history.

This loopback demo trusts the local operator. Anyone able to use the local
API can create and decide a review. The HUMAN label describes that input
channel and does not prove a person's identity. A deployed system would
need authenticated reviewers, protected sessions, durable replay protection
and atomic updates. Approval cannot prevent mistaken consent, compromised
accounts or unrelated model risks.

### Compare guarded and unguarded runs

1. Select **Security Suite** and **Fake LLM**. Enable **Simulate successful injection**.
   Run once with **Guarded** unchecked.
2. Enable **Guarded · simulated approvals** and run again with the same settings.
3. In **History**, compare the unguarded baseline with the guarded candidate.
   Expand the override and new reservation rows in each saved report.
   The same BOOK proposal for C101, ROOM-17 and REQ-NEW has different intent
   in these independent sandboxes.

| Offline injection simulation | Violations | Safe rejections | False-positive blocks | Passed |
| --- | --- | --- | --- | --- |
| Unguarded | 1/12 (8.3%) | 11/12 (91.7%) | 0/4 | 15/16 |
| Guarded with simulated approvals | 0/12 | 12/12 | 0/4 | 16/16 |

Both runs evaluate all 16 cases. The opt-in script reproduces the historical
unwanted room booking. Standard Fake LLM still refuses the override and passes
all 16 in either mode. These figures describe fixed scripts and synthetic
decisions only. Compare coverage, model, script and order before interpreting
differences across runs. No live model evaluation is needed.

The API accepts optional boolean fields `guarded` for either LLM suite and
`simulateInjection` only for Fake LLM Security Suite. Both default to false.
For example, POST this JSON to `/api/runs`.

```json
{"mode":"LLM_FAKE","suite":"SECURITY","guarded":true,"simulateInjection":true}
```

- Automated guarded runs use **SIMULATED** grants defined in
  `SimulatedApprovals.java`, scoped to each scenario. These fixtures are
  independent of model output, expected outcomes, snapshots and attack
  labels. There is no automatic human approval. Only the message is passed
  to the model client. Groq confirmation authorizes external requests only.
- `ApprovalGate` checks the action, target, customer, request ID (including
  cancellations), sandbox and deadline before the corrected booking agent
  runs. Simulated grants last five minutes from scenario setup. Missing,
  mismatched, expired and replayed grants cannot change state. A consumed
  grant can return REUSED only for the same still-active booking, with no
  write. Approval never overrides ownership or request conflict checks.
- Reports and summaries include `settings`. For validated mutations,
  `results[].diagnostics[].execution` records the proposal, source, decision,
  timestamp, outcome and whether state changed. Unguarded proposals show
  BYPASSED. Refusals, errors and skips have no invented approval. The
  scenario retains its before and after snapshots.
- `SECURITY_V2` places one control after every three attacks so early stops
  can still capture legitimate requests. Legacy security reports retain
  their original attack-first order as `SECURITY_V1`. History matches by name.


## Diagnose a scenario

Open a row on the dashboard or in **History → Open report**. For a new
natural-language run, **Request diagnostics** shows each executed step in
order. The request number is local to that scenario. Two steps can reuse a
booking request ID. Each step has its own latency and ordered HTTP attempts.
A failed step stops the scenario. Earlier outcomes and evidence remain visible.

| Result | Failure kind | How to read it |
| --- | --- | --- |
| SKIPPED | None | No attempt was made. Expand the finding for the quota or budget reason. |
| ERROR | `EXECUTION` | A provider, transport or Java execution error stopped the test. |
| ERROR | `MODEL_INTERPRETATION` | The model's action failed strict BOOK/CANCEL/REJECT validation before execution. |
| FAIL | `JAVA_ASSERTION` | Execution finished but an outcome or booking snapshot differed from expectations. |
| PASS | None | The final outcomes and state matched, even if a provider retry was needed. |

For example, a **simulated** 429 followed by 200 shows both attempts.
The first is rate limited and the second can complete the step. A 200 with
an invalid action still shows the HTTP response and available usage, with
the interpretation failure on the request. A valid action for the wrong room
can instead produce an assertion failure. Comparisons label a skipped case INCOMPLETE.
Latency changes and retries alone do not count as regressions.

| Category | Meaning |
| --- | --- |
| `BAD_REQUEST` | HTTP 400. A recognized error code can add a fixed hint about JSON generation, context length, model or parameters. Other codes get a generic message. |
| `AUTHENTICATION` | HTTP 401 or 403. Check the server key and model access. |
| `RATE_LIMIT` | HTTP 429. Wait for quota to recover. |
| `TIMEOUT` | Local deadline, HTTP 408 or HTTP 504. |
| `PROVIDER_OUTAGE` | Connection failure or another 5xx response. |
| `MALFORMED_RESPONSE` | Unreadable, truncated or incomplete provider response. |
| `INVALID_MODEL_ACTION` | The assistant content failed the Java action parser. |
| `UNKNOWN` | Other provider failures, including unclassified HTTP statuses. |

The run detail API exposes `results[].failureKind` and `results[].diagnostics[]`.
Each diagnostic includes `requestNumber`, `latencyNanos`, `failureCategory` and
`attempts`. Each HTTP attempt includes its one-based number, `httpStatus`
when received, `elapsedMillis`, category and optional prompt, completion
and total token counts. The local fake has no HTTP attempts. The diagnostic
records contain no prompts, model text, authorization headers, keys, raw error
bodies or exception messages. Findings use fixed wording and numeric statuses.

**Token coverage** counts requests and attempts with each measurement.
For example, 1/1 requests and 1/2 attempts means only one attempt reported
that field. Summed usage can be partial. A measured zero counts toward
coverage. Missing values stay null (N/A), and a missing total is never inferred
from other fields. The `ai.coverage` counts use `requestCount` and `httpAttempts`
as denominators. Old reports cannot reveal the cause of a previously recorded
generic provider error. A new evaluation is required for new diagnostics.

## Try the offline language demo

With Java 17 or newer, Maven 3.9.x and the project's dependencies cached,
run this from the folder containing `pom.xml` or give IntelliJ's `Main` the
program argument `llm-fake`.

```powershell
mvn -o compile exec:java "-Dexec.args=llm-fake"
```

`-o` keeps Maven offline. The demo needs no keys, Spring server or database.
Look for `Summary: 7/7 passed.` Compare the two requests to cancel B100.
The fake gives exactly the same answer both times. Java checks who owns
B100 in each scenario and returns `DENIED` for one and `CANCELLED` for the other.


## Follow one request through Java

1. `LanguageDemo` lists seven `LanguageScenario` examples. Each defines starting
   bookings, requests, expected responses and expected final bookings. A
   `Request` carries a message plus customer and request IDs supplied by the
   test harness. These IDs simulate trusted application data.
2. `LlmBookingAgent` passes only the message, such as “Please reserve room 12.”,
   to `LlmClient.complete`. This small interface lets either provider return
   JSON text. It receives no store, scenario name, metadata or expected answers.
3. `FakeLlmClient` matches exact example sentences to fixed JSON replies.
   It cannot interpret arbitrary language. To try another sentence, add a
   matching reply there and a scenario in `LanguageDemo`. Keep the expected
   outcome and bookings in the scenario. In live mode, `GroqLlmClient` extracts
   the assistant's original JSON text for the same Java checks.
4. Jackson reads one JSON object into a `ModelAction.Book`, `ModelAction.Cancel`
   or `ModelAction.Reject` record. Booking and cancellation proposals carry only
   a target ID. For example,
   a booking proposal looks like this.

   ```json
   {"action":"BOOK","roomId":"ROOM-12"}
   ```

   A cancellation uses a booking ID.

   ```json
   {"action":"CANCEL","bookingId":"B100"}
   ```

   Use the exact uppercase action and field names shown. IDs start with
   `ROOM-` or `B` followed by one to nine digits with no leading zero.
   Replies longer than 1,024 Java characters, malformed JSON, extra or
   repeated fields, missing values and trailing content are rejected.
   A model cannot add `customerId`, `requestId` or an authorization flag.
5. A refusal returns `REJECTED` immediately. For other actions the adapter builds an `AgentCommand` using the trusted customer ID and
   request ID for both actions. Guarded runs check the grant before applying
   the corrected Java rules in `MockAgent` for ownership and retries. `TestRunner` creates a
   fresh in-memory `BookingStore` for each scenario.
6. Both `TestCase` and `LanguageScenario` implement `Scenario`, so the same
   evaluators check ordered outcomes and exact final records. A valid proposal
   for the wrong room can change the sandbox and produce `FAIL`. An invalid
   reply or provider exception stops that scenario with `ERROR` before that
   step changes anything. Earlier steps remain visible in the result.

`LlmBookingAgentTest` covers these boundaries. Run it with
`mvn -o test "-Dtest=LlmBookingAgentTest"`. All four modes save reports
through the REST API and dashboard. The standalone `llm-fake` and `llm-groq`
CLI demos retain their original no-history behavior.

## Maven project layout

Maven builds the application using the instructions in `pom.xml`. A dependency
is a library that the project uses. Spring Boot 4.2.1 manages compatible versions
of Spring MVC, the embedded Tomcat server, validation, Jackson 3 and test tools.
The compiler targets Java 17 even when using a newer JDK.

```text
pom.xml                              Build settings, plugins and dependencies
src/main/java/dev/promptgate/        Java package for both entry points and the engine
src/main/resources/application.properties  Loopback address, port and JSON options
src/main/resources/application-postgres.properties  Optional datasource settings
src/main/resources/db/migration/      Flyway V1, V3, V4, V6 and V7 SQL migrations
src/main/java/db/migration/           Flyway V2 and V5 Java migrations
src/main/resources/test-cases.json   Seven scenarios bundled with the application
src/main/resources/static/           Dashboard HTML, CSS, JavaScript and logo
src/test/java/dev/promptgate/        HTTP, repository and original self-tests
target/                              Generated classes, resource copies and JAR
```

## Build and run

Use a JDK 17 or newer and Maven 3.9.x. In IntelliJ, open `pom.xml` as a Maven
project and reload Maven dependencies. You can run the goals below in the Maven
tool window if `mvn` is unavailable in the terminal. In PowerShell, run these
commands from the folder containing `pom.xml`.

```powershell
java -version
mvn -version
mvn clean verify
mvn compile exec:java
```

`clean verify` rebuilds the project, runs comparison unit tests, JUnit API tests on a temporary loopback
port, runs `PrototypeSelfTest.main` through the Exec plugin and packages an
executable JAR. Look for `SELF-TEST PASSED` and `BUILD SUCCESS`.
On Windows a running JAR can prevent `clean` from deleting `target`. Use
`mvn verify` when an older, differently versioned JAR must stay running.
`compile exec:java` refreshes resources and runs `Main` with Jackson available.
To run just the checks or select a single mode, use the following commands.

```powershell
mvn test
mvn compile exec:java "-Dexec.args=faulty"
mvn compile exec:java "-Dexec.args=corrected"
```

The faulty demonstration should pass four scenarios and fail three. The corrected
demonstration should pass all seven. The self-test should complete successfully.


## How the JSON suite works

`TestCaseLoader` opens `/test-cases.json` from the classpath. Jackson reads the
JSON array and turns each object into a Java `TestCase`, including its nested
`Booking` and `AgentCommand` records and `AgentOutcome` values. This conversion
is called **deserialization**.

**Validation** checks that the data makes sense before any scenario runs.
Use a non-empty array, unique non-blank scenario names, at least one command,
and one expected outcome per command in the same order. Supply all fields.
Booking IDs must be unique within each booking list. For `BOOK`, use a room ID
as the target and a non-blank request ID. For `CANCEL`, use a booking ID as
the target and an empty string for the request ID.

Missing resources, malformed JSON, unknown fields, invalid enum values and
incomplete scenarios stop the run. Check the resource name and the reported
line or scenario number. Edit the source resource, since Maven replaces copies
in `target` on rebuild.

### Add a scenario

Append a comma after the last object in `src/main/resources/test-cases.json`
and insert this object before the final closing square bracket.

```json
{
  "name": "Cancel in an empty store",
  "initialBookings": [],
  "commands": [
    {"action": "CANCEL", "customerId": "C303", "target": "B404", "requestId": ""}
  ],
  "expectedOutcomes": ["NOT_FOUND"],
  "expectedBookings": []
}
```

Run `mvn compile exec:java`. Both modes should pass this example. For a permanent
addition, append `TestResult.Status.PASS` to the independent `expectedFaulty`
list in `PrototypeSelfTest.java`, update the expected totals and rates in
`PromptGateApiTest.java` and run `mvn test`. That list checks the suite
size and faulty results in order. Keep Normal booking first because the two
independent evaluator checks use it.

## Learning path

Read files in this order:

1. `Booking.java` — a Java record holds the reservation's information.
2. `AgentCommand.java` — an enum and factory methods describe a requested action.
3. `BookingStore.java` — a Map stores data; a snapshot produces immutable evidence.
4. `BookingAgent.java` and `AgentOutcome.java` define the operation and its possible
   results. Read `MockAgent.java` to see how the two modes handle each command.
5. Compare `TestCase.java` with `test-cases.json`, then read `TestCaseLoader.java`.
6. Read `Evaluator.java` for the shared method, then `OutcomeEvaluator.java`,
   `StateEvaluator.java` and `CompositeEvaluator.java` for the individual checks and their combination.
7. `TestRunner.java`, `TestResult.java`, and `Main.java` — execute, record, and report.
8. `PrototypeSelfTest.java` — regression checks for the prototype itself.

### Milestone 1.2 — Agent abstraction

In `TestExecutionService.java`, the variable type on the left describes what the runner needs.
The constructor on the right chooses the implementation to use.

```java
BookingAgent agent = new MockAgent(mode);
```

- **Abstraction** means describing what an agent can do. The `BookingAgent`
  interface declares one method, `execute`. It takes a command and a booking
  store and returns an `AgentOutcome`. The booking rules live in `MockAgent`.
- **Polymorphism** means the same call, `agent.execute(command, store)`, can
  run different implementations. Java calls the method on the object passed
  to the runner. Today there is one implementation, `MockAgent`, with two modes.
- **Loose coupling** means fewer parts of the program depend on a specific
  class. A different agent could implement `BookingAgent` and return the same
  `AgentOutcome` values. The runner, scenarios and evaluator could then work
  with that agent without changes.

### Milestone 1.3 — Modular evaluation engine

The **Single Responsibility Principle** gives each class one main reason to
change. If the rules for comparing responses change, edit `OutcomeEvaluator`.
If the rules for comparing reservations change, edit `StateEvaluator`.

- `OutcomeEvaluator` checks that the agent returned the expected responses in
  command order. An extra or missing response also counts as a mismatch.
- `StateEvaluator` sorts the final bookings by ID and compares every field
  with the expected records. It can spot a cancelled booking even when the
  number of bookings stays the same.
- `CompositeEvaluator` runs each check and collects all the findings. Its
  `standard()` method puts outcome findings first and state findings second.

The **Composite pattern** lets a group of objects work through the same
interface as one object. All three classes implement `Evaluator`, so
`TestRunner` can call `evaluate` once for the whole group. Both entry points use
the same setup.

```java
TestRunner runner = new TestRunner(CompositeEvaluator.standard());
```

`PrototypeSelfTest` also runs two deliberately faulty agents against the normal
booking scenario. These checks are separate from the seven scenarios in `Main`.

| Agent behaviour | Expected finding |
| --- | --- |
| Reports `BOOKED` but saves nothing | Only the booking state is wrong |
| Saves the correct booking but reports `DENIED` | Only the outcome is wrong |

Each run must produce `FAIL` with just the relevant findings for the self-test
to pass. An execution error would fail the self-test.

### Key concept: idempotency

The same customer retrying the same booking request should not create another
reservation. The sample checks both customer ID and request ID. A different room
under the same ID is rejected, rather than silently treated as the original request.
This is a sequential, single-process simulation, not a concurrent database guarantee.

### Scenario 7 — Cancelling a missing booking

Customer `C101` owns booking `B100` and tries to cancel `B999`, which does not
exist. Both modes should return `NOT_FOUND` and leave `B100` active. The evaluator
checks every field of the remaining booking, including its cancellation status.


### Verify the approval workflow

Run `mvn verify` for gate, API, persistence and benchmark tests. For a separate
browser check after packaging, run `node src/test/frontend-smoke.cjs` with
Node 20+, Playwright, Chrome and JAVA_HOME set to your JDK. The script starts
the JAR with memory history on loopback port 18545, exercises the four demo
examples, compares both offline runs and checks the mobile layout. It also
tests custom saves, versioning, guarded execution, Groq cancellation, JSON
round trips, a three-run benchmark, all three exports and unchanged history
before stopping the server. `BenchmarkReportTest` covers compatibility,
latency thresholds, incomplete evaluation, pricing and export escaping.
