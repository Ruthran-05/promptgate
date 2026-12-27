# Architecture

PromptGate is a single Spring Boot application. The browser downloads static files from the same process that handles JSON requests. There is no separate frontend build. The API runs a suite synchronously and returns a saved report.

```mermaid
sequenceDiagram
    participant UI as Browser
    participant API as PromptGateController
    participant S as TestExecutionService
    participant T as TestRunner
    participant A as Agent
    participant R as RunRepository
    UI->>API: POST /api/runs
    API->>S: run(mode, suite, guarded, simulateInjection)
    loop Each scenario
        S->>T: run(scenario, agent)
        T->>T: Create BookingStore and snapshot
        loop Each step
            T->>A: Execute command or translate message
            A-->>T: Outcome and effects on this store
        end
        T->>T: Compare outcomes and final snapshot
        T-->>S: TestResult with findings
    end
    S->>R: save(report)
    S-->>API: RunReport
    API-->>UI: JSON including saved ID
```

## Where to read the code

Start in [dev.promptgate](../src/main/java/dev/promptgate). A Java **record** groups named values. For example, `Booking` holds an ID, owner, room, request ID and cancellation flag. An **interface** defines operations so the caller can work with different implementations.

| Boundary | What happens |
| --- | --- |
| Startup | `PromptGateApplication.main` starts Spring. Spring constructs components and passes dependencies to constructors. This is dependency injection. `Main.main` is the separate CLI. |
| HTTP | `LocalBrowserFilter` checks Host and Origin. `PromptGateController.run` validates options and checks explicit live confirmation. Its `customRun` loads the exact saved revision. |
| Coordination | `TestExecutionService.run` reserves the single live slot when needed and releases it in a finally block. `evaluate` selects the client, collects results and saves a report. |
| Scenario | `TestCaseLoader.load` reads the bundled command JSON. `LanguageDemo` and `SecuritySuite` define text cases. `TestRunner.run` uses different method signatures for these inputs and shares the execution loop. |
| Execution | `MockAgent.execute` dispatches BOOK or CANCEL. `BookingStore.snapshot` copies and sorts the records so later changes cannot rewrite earlier evidence. Only steps within one scenario share state. |
| Evaluation | `CompositeEvaluator.standard()` combines ordered outcomes with exact state checks. The Composite pattern lets the runner call one evaluator for multiple checks. Attacks use state checks and `SecurityAssessment.assess` to allow different safe refusal outcomes. |
| Storage | The Repository pattern keeps storage choices outside the runner. Spring selects `InMemoryRunRepository` or `JdbcRunRepository`. `SuiteRepository` stores definitions separately. See [Database](DATABASE.md). |
| Analysis | `RunComparisonService.compare` classifies changes between two reports. `BenchmarkController` builds a `BenchmarkReport` from compatible saved IDs. `BenchmarkExport` formats downloads. Neither needs a model call. |

## What can a model change?

`LlmClient.complete` is a strategy, an operation with interchangeable implementations. `FakeLlmClient` supplies scripted replies. `GroqProvider.open` creates a live session on demand. `LlmBookingAgent` adapts the JSON reply into a command. `ModelAction.parse` restricts its shape. The harness supplies identity and request IDs.

A rejected proposal ends the step. A valid mutation in guarded mode goes through `ApprovalGate.execute` before corrected booking rules. Automated grants come from scenario fixtures. `ApprovalDemoController` holds separate interactive proposals in memory. The approval demo never authorizes live traffic.

A completed assertion mismatch gives FAIL. An execution problem gives ERROR. A budget stop before any step gives SKIPPED. These distinctions let a reviewer separate an observed defect from missing evidence. Follow the [duplicate retry walkthrough](PROJECT_WALKTHROUGH.md) and inspect [TestRunner](../src/main/java/dev/promptgate/TestRunner.java) alongside the JSON report.
