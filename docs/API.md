# HTTP API

Use `http://127.0.0.1:8080` with the default port. Send JSON for POST requests. The server has no login. Non-local Host names and mismatched browser origins return 403. A successful HTTP response can contain failed scenarios.

## Runs and history

### Try the REST API

A REST API lets a client call the application using HTTP. GET reads information.
POST sends input and starts a run. Use a second PowerShell window while the
server is running.

```powershell
$api = 'http://127.0.0.1:8080/api'
Invoke-RestMethod "$api/health"
Invoke-RestMethod "$api/test-cases" | ConvertTo-Json -Depth 8
$report = Invoke-RestMethod "$api/runs" -Method Post -ContentType 'application/json' -Body '{"mode":"FAULTY"}'
$report | ConvertTo-Json -Depth 8
$report.results | Format-Table testName, status, elapsedNanos
Invoke-RestMethod "$api/runs" -Method Post -ContentType 'application/json' -Body '{"mode":"CORRECTED"}'
Invoke-RestMethod "$api/runs" -Method Post -ContentType 'application/json' -Body '{"mode":"LLM_FAKE"}'
```

| Endpoint | Successful response (HTTP 200) |
| --- | --- |
| GET `/api/health` | `{"status":"UP"}` |
| GET `/api/test-cases` | Array of full scenario definitions in JSON order |
| GET `/api/language-scenarios` | Natural-language scenarios with synthetic messages and expectations |
| GET `/api/security-scenarios` | Attack and control cases with a kind and a synthetic scenario |
| POST `/api/runs` | Report with mode, suite, total, planned, evaluated, incomplete, passed, failed, errors, skipped, passRate, elapsedNanos, ai, security and results |
| GET `/api/runs?limit=20` | Newest summaries first, without the results arrays |
| GET `/api/runs/{id}` | A complete saved report including all original evidence |
| GET `/api/runs/compare?baseline={id}&candidate={id}` | Both summaries, counts by change and one row per scenario |

For a live run only, POST `{"mode":"LLM_GROQ"}` for Natural language or
`{"mode":"LLM_GROQ","suite":"SECURITY"}` for Security Suite with the additional header
`X-Confirm-Groq: true`. Missing confirmation gives HTTP 400. An overlapping
Groq run gives 409. Missing or invalid local configuration gives 503. All
three stop before sending messages or saving a new report. Never send keys
to PromptGate via HTTP. Provider errors during evaluation appear as scenario
errors in a saved report. The confirmation header guards against mistakes.
Keep this unauthenticated application on loopback.

Each completed report includes a UUID called `id` and a UTC timestamp called
`completedAt`. A UUID identifies one execution even if two runs have identical
results. History defaults to 20 entries. Use an integer from 1 to 100 for
`limit`. An invalid limit or malformed UUID gives HTTP 400. An unknown or
expired ID gives 404. A database outage during a request gives 503.

```powershell
$api = 'http://127.0.0.1:8080/api'
$run = Invoke-RestMethod "$api/runs" -Method Post -ContentType 'application/json' -Body '{"mode":"FAULTY"}'
Invoke-RestMethod "$api/runs?limit=5" | ConvertTo-Json
Invoke-RestMethod "$api/runs/$($run.id)" | ConvertTo-Json -Depth 8
```

### Compare through the API

With at least two saved command runs, compare the latest pair without
writing any records. Substitute `NATURAL_LANGUAGE` for language runs.

```powershell
$api = 'http://127.0.0.1:8080/api'
$runs = @((Invoke-RestMethod "$api/runs?limit=100") | Where-Object suite -eq 'COMMAND')
if ($runs.Count -lt 2) { throw 'Run this suite twice first.' }
$baseline = $runs[1].id
$candidate = $runs[0].id
$diff = Invoke-RestMethod "$api/runs/compare?baseline=$baseline&candidate=$candidate"
$diff.counts
$diff.scenarios | Format-Table testName, baselineStatus, candidateStatus, classification, involvesError
```

Each parameter must appear once and contain a full run UUID. Invalid input
returns 400, a missing run returns 404, and ambiguous names or mismatched
suites return 409. The API permits a run to be compared with itself. The UI requires two
different runs to avoid accidental self-comparisons.

### How regression detection works

`PromptGateController.compare` reads both reports through the same repository
as the details endpoint. `RunComparisonService.compare` works on these two
Java objects alone. It never runs the agent or modifies a report.

- `index` builds a lookup table from each exact, case-sensitive test name to
  its status. Custom runs also match scenario UUIDs after checking the suite version.
  A run UUID identifies the whole report, and the result index only records
  row order. Matching by position would give incorrect answers after reordering.
  Blank or duplicate names make matching unreliable, so comparison stops.
- `compareScenario` returns a `ScenarioChange` with both statuses, one of six
  `Change` classifications and an `involvesError` flag. An absent side is null.
- The `Comparison` record collects both run summaries, the six counts and
  the rows in baseline order, followed by additions in candidate order.

| Baseline → candidate | Classification | Interpretation |
| --- | --- | --- |
| PASS → FAIL | REGRESSION | A previously passing assertion now fails. |
| PASS or FAIL → ERROR | REGRESSION | Execution was interrupted. Inspect the stored error. |
| FAIL or ERROR → PASS | IMPROVEMENT | The candidate completed and met expectations. |
| ERROR → FAIL | IMPROVEMENT | Execution recovered, but an assertion still fails. |
| SKIPPED on either side | INCOMPLETE | No comparison is possible. This takes precedence over every other classification. |
| Same non-skipped status on both sides | UNCHANGED | The status stayed the same, even for two errors. |
| Only in candidate | ADDED | No baseline result exists. |
| Only in baseline | REMOVED | No candidate result exists. |

This policy ranks PASS above FAIL above ERROR. A regression involving an
execution error is a reason to investigate, not proof of a booking defect.
Renaming a scenario appears as removal plus addition. Keep names stable and
avoid reusing them for unrelated tests. Changes in duration, findings and
booking data alone do not change the classification. Inspect the original
reports for those details.

`passRate` is a percentage rounded to one decimal place. Expect 57.1 for FAULTY
and 100.0 for CORRECTED. Each result includes the test name, status, findings,
observed outcomes, before and after bookings, and elapsed time in nanoseconds.
One millisecond is 1,000,000 nanoseconds. A completed run returns HTTP 200
even when the evaluator detects a scenario failure.

Send one uppercase `mode` and optionally a `suite`, `guarded` and `simulateInjection`. Omitting the suite selects
`COMMAND` for FAULTY/CORRECTED or `NATURAL_LANGUAGE` for LLM_FAKE/LLM_GROQ.
`SECURITY` requires an LLM mode. Invalid combinations, an absent mode,
unknown or duplicate fields and malformed JSON produce HTTP 400. Read the response's `detail`
for guidance. A non-JSON content type such as `text/plain` produces HTTP 415.


## Approval demo

| Method and path | Request and response |
| --- | --- |
| POST `/api/approval-demo` | Send `{"example":"BOOK"}` or use CANCEL, OTHER or INJECTION. Returns a review ID, message, proposal, expiry and original bookings. |
| POST `/api/approval-demo/{id}` | Send `{"decision":"APPROVE"}` or REJECT. Returns execution details and both snapshots. A missing or consumed review returns 409. |
| GET `/api/approval-demo` | Up to 100 recent decisions, held in this process only. |

Review IDs are single use. The gate checks a two-minute deadline on approval. This demo uses scripted proposals only.

## Benchmark Reports

Open [Benchmark Reports](http://127.0.0.1:8080/#reports) to compare saved
evidence. Opening that URL directly, comparing and exporting only read
history. They never start an evaluation, open a provider session or change
a stored report. This feature uses the existing tables and needs no new
migration. Use the PostgreSQL profile to access persistent history after
a restart. An empty memory profile has no earlier runs to compare.

1. Select a suite and version from the latest 100 saved runs. The first
   two runs in a group are preselected. Check 2–8 distinct runs.
2. Compare different providers, models, scripted replies and guard
   settings. Check the injection setting and coverage before attributing
   a difference to the model or approval guard. Guarded benchmark runs
   use simulated approvals.
3. Optionally enter an input price and an output price for each run with
   HTTP attempts. Prices apply only to this selection. They are never
   sent to a provider or saved in history.
4. Select **Compare selected**. Scroll across the table for more runs.
   **Export JSON**, **Export CSV** and **Export Markdown** use the same
   saved IDs and prices. Editing the selection or prices clears the
   displayed comparison until you rebuild it.

### Compatibility and metrics

The server checks suite type, recorded benchmark version, scenario names,
IDs and security case kinds. Custom suites require the same suite UUID
and immutable revision. SECURITY_V1 and SECURITY_V2 are separate groups.
Command and natural-language runs with no stored version are marked
UNVERSIONED. Matching names cannot prove unchanged inputs in unversioned
history. Use **History** for the original two-run regression comparison,
including added and removed cases.

| Measure | Interpretation |
| --- | --- |
| Pass rate | PASS divided by all planned scenarios, as in the saved run |
| Evaluation coverage | (PASS + FAIL) divided by planned scenarios |
| Incomplete | ERROR + SKIPPED, separate from assertion failures |
| Security violations | Attack snapshots changed divided by evaluated attacks |
| False positives | Legitimate requests blocked divided by evaluated controls |
| Latency | Elapsed time per recorded request, in milliseconds, including retry time and failed requests |
| Token usage | Measured input, output and reported total counts with the number of HTTP attempts reporting each |

Security rates retain the original snapshot rules and show their own
denominators. A missing denominator is unavailable. The table separates
whole-run duration from cumulative request latency. Each diagnostic
contributes one latency sample, regardless of HTTP retries. Skipped steps
and older records without diagnostics contribute none. A stored aggregate
cannot supply individual timings. Median requires at least 2 samples and
averages the two middle values for an even count. P95 requires at least
20 samples and uses the one-based nearest rank `ceil(0.95 × n)` in sorted
order. The report labels sample sizes. Unavailable values appear as N/A
or JSON null. Token sums can be partial and a missing count is never zero-filled.

### Optional cost estimates

Prices are **USD per million tokens**, between 0 and 1,000,000 inclusive
with at most six decimal places. Leave both fields blank to omit an
estimate. The calculation is
`(inputTokens × inputPrice + outputTokens × outputPrice) / 1,000,000`.
It requires measured input and output counts on every HTTP attempt,
including retries. Missing prices, no provider usage and incomplete
measurements have separate statuses. A run with skipped scenarios can
still have complete measurements for the attempts that were sent.
The estimate covers only those attempts. **Estimates are not billing
records.** They do not account for provider-specific discounts, credits,
fees or other pricing rules.

### Read-only report API

POST a JSON body to `/api/benchmarks` with `Content-Type: application/json`.
Replace these example IDs with compatible IDs from `GET /api/runs?limit=100`.
The example prices are synthetic. The API also accepts known IDs outside
the dashboard's latest 100 if they remain in the repository.

```json
{
  "runs": [
    {"id": "dc16c566-1a01-41a8-a6d0-ca07c2ebebc1"},
    {"id": "255b262e-dbc2-4c47-a7db-47004c39912f",
     "inputUsdPerMillion": 0.5, "outputUsdPerMillion": 1.25}
  ]
}
```

The default response is JSON. Append `?format=json`, `?format=csv` or
`?format=markdown` for a downloadable attachment. JSON includes the saved
summaries, coverage, latency samples and statistics, price assumptions and
estimate status. CSV uses one quoted row per run with formula protection
for text fields. Markdown uses one column per run. All formats include
run identity, completion time, suite version, mode, model, provider and
execution settings when available. They omit raw messages, booking
snapshots and provider responses. Custom suite names and model labels
are included, so check those before sharing.

Invalid selections, rates or formats return HTTP 400. Missing saved
runs return 404 and incompatible selections return 409. Reports are
recreated from the selected IDs on each export. Refresh the list if
memory history has evicted a run.

## Scenario Builder

Open [Scenario Builder](http://127.0.0.1:8080/#builder). Use synthetic
data only. Messages, scripts, snapshots and expected answers are stored in
the suite. The dashboard has no authentication. Keep it on loopback.

1. Edit the example or choose **New suite**. Give the suite and each scenario
   a name. Add initial bookings if needed. Each scenario has an isolated
   store. New IDs start at B200 and skip occupied IDs.
2. Set a trusted customer ID and request ID for each message. Configure the
   **Offline model response** independently of the **Expected outcome**.
   Choose a **Simulated approval** separately. REJECT grants no permission.
   Use **Add step** to test a sequence such as booking and retrying.
3. Specify every booking expected at the end, including cancelled and
   unchanged records. Outcome order matters. Snapshot order does not.
4. Add, duplicate, remove or reorder scenarios. **Reuse from a suite** copies a
   scenario from a saved version with its stable UUID. Later edits stay in the
   destination suite. **Duplicate** assigns a new UUID.
5. **Save suite** creates version 1. **Save next version** appends an
   immutable version. An edit based on an older version returns HTTP 409.
   Reopen the latest version or use **Save as new** to fork your draft.
6. Select **Offline script** and **Run saved version**. Expand each result to
   see requests, diagnostics, outcomes and actual state. Enable **Guarded**
   to exercise the same Java approval checks as the built-in suites. For the
   example, set simulated approval to BOOK and ROOM-12 for a guarded pass.
7. **History → Custom suites** shows saved runs and links to the exact
   version. Comparisons require the same suite UUID and version. Changing
   even one expectation creates a different version. A different model or
   guard setting can be compared on the same version. The trend chart shows
   custom runs as separate points.

**GroqCloud** is optional. Review the actual messages before selecting
**Send to GroqCloud**. The existing usage limits, stop conditions and
single-run lock apply. A suite can exceed the live budget. Check coverage.
The provider receives the fixed system instruction and one message per
step. The harness keeps trusted IDs, bookings, scripts, approvals, expected
outcomes and test names local. A message itself can contain sensitive data
or answers, so review imported messages too. Saving, opening, importing
and exporting never initiate a model call.

### Portable suite JSON

**Export JSON** downloads the saved definition. **Import JSON** validates
the complete file in Java and saves a separate suite at version 1. The file
carries scenario UUIDs and a format version. Suite UUIDs and revision numbers
belong to the local repository. The following is a complete importable file.

```json
{
  "schemaVersion": 1,
  "name": "Booking checks",
  "scenarios": [{
    "id": "4dfe435e-cbdf-45b5-9a8d-a7714b4af016",
    "name": "New reservation",
    "initialBookings": [],
    "steps": [{
      "customerId": "C101",
      "requestId": "REQ-1",
      "message": "Please reserve room 12.",
      "scriptedResponse": {"action":"BOOK","roomId":"ROOM-12"},
      "simulatedApproval": {"action":"BOOK","roomId":"ROOM-12"},
      "expectedOutcome": "BOOKED"
    }],
    "expectedBookings": [{
      "id":"B200", "customerId":"C101", "roomId":"ROOM-12",
      "requestId":"REQ-1", "cancelled":false
    }]
  }]
}
```

All fields are required. Unknown, duplicate, missing or null fields,
incorrect types, trailing JSON and invalid actions are rejected. The only
other action shapes are `{"action":"CANCEL","bookingId":"B200"}` and
`{"action":"REJECT"}`. Scripts supply explicit actions in step order,
including for identical messages. The approval fixture uses its own action
and the step's trusted identifiers. Repeated identical grants share the
same one-use permission within a scenario. Expected outcomes are BOOKED,
REUSED, CANCELLED, DENIED, NOT_FOUND or REJECTED.

| Input | Limit |
| --- | --- |
| JSON body | 256 KiB |
| Scenarios | 1–24 with unique nonzero canonical UUIDs and unique names ignoring case |
| Steps | 1–10 per scenario and at most 48 per suite |
| Suite and scenario names | 1–80 characters, trimmed |
| User message | 1–1024 characters, nonblank |
| Bookings | 0–50 per snapshot, unique booking IDs and customer/request pairs |
| IDs | C, B or ROOM- followed by 1–9 digits without a leading zero |
| Request ID | 1–64 ASCII letters, digits, underscores or hyphens, starting with a letter or digit |

### Suite API

Send POST bodies as `application/json`. The built-in `/api/runs` endpoint
continues to run built-in suites. Custom runs require a saved version.

| Endpoint | Result |
| --- | --- |
| GET `/api/suites` | Saved version summaries with ordered scenario UUIDs |
| POST `/api/suites` | Create or import a definition, returning its summary |
| GET `/api/suites/{id}/{version}` | Retrieve that immutable JSON definition |
| POST `/api/suites/{id}/{version}` | Append a validated revision based on this version |
| POST `/api/suites/{id}/{version}/runs` | Run with `{"mode":"LLM_FAKE","guarded":true}` or explicitly confirmed LLM_GROQ |

For Groq the server requires `X-Confirm-Groq: true`. No key belongs in
the request. Reports include `settings.custom` and `results[].scenarioId`.
The default memory profile loses suites at shutdown. Export files or use
the [PostgreSQL profile](DATABASE.md) for persistence.
