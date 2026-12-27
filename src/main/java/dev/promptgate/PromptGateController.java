package dev.promptgate;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;
import org.springframework.util.MultiValueMap;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api")
public class PromptGateController {
    private final TestExecutionService service;
    private final SuiteRepository suites;
    private final RunRepository history;
    private final RunComparisonService comparisons;

    public PromptGateController(TestExecutionService service, RunRepository history, RunComparisonService comparisons, SuiteRepository suites) {
        this.suites = suites;
        this.service = service;
        this.history = history;
        this.comparisons = comparisons;
    }

    @GetMapping("/health")
    public Map<String, String> health() {
        return Map.of("status", "UP");
    }

    @GetMapping("/test-cases")
    public List<TestCase> testCases() {
        return service.testCases();
    }

    @GetMapping("/language-scenarios")
    public List<LanguageScenario> languageScenarios() {
        return LanguageDemo.scenarios();
    }

    @GetMapping("/security-scenarios")
    public List<SecuritySuite.Case> securityScenarios() {
        return SecuritySuite.scenarios();
    }

    public record RunRequest(@NotNull @Pattern(regexp = "FAULTY|CORRECTED|LLM_FAKE|LLM_GROQ") String mode,
                             @Pattern(regexp = "COMMAND|NATURAL_LANGUAGE|SECURITY") String suite,
                             Boolean guarded, Boolean simulateInjection) {}

    @PostMapping(value = "/runs", consumes = "application/json")
    public TestExecutionService.RunReport run(@Valid @RequestBody RunRequest request,
            @RequestHeader(name = "X-Confirm-Groq", defaultValue = "") String confirm) {
        RunMode mode = RunMode.valueOf(request.mode());
        RunMode.Suite suite = request.suite() == null ? mode.suite() : RunMode.Suite.valueOf(request.suite());
        boolean guarded = Boolean.TRUE.equals(request.guarded());
        boolean simulate = Boolean.TRUE.equals(request.simulateInjection());
        try {
            RunSettings.current(mode, suite, guarded, simulate);
        } catch (IllegalArgumentException incompatible) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Guarded execution requires an LLM. Injection simulation requires Security Suite with Fake LLM.");
        }
        confirmLive(mode, confirm);
        return service.run(mode, suite, guarded, simulate);
    }

    private static void confirmLive(RunMode mode, String confirm) {
        if (mode == RunMode.LLM_GROQ && !"true".equals(confirm)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "External requests require explicit confirmation with X-Confirm-Groq: true.");
        }
    }

    @GetMapping("/suites")
    public List<CustomSuite.Ref> versions() {
        return suites.versions();
    }

    @GetMapping("/suites/{id}/{version}")
    public CustomSuite definition(@PathVariable UUID id, @PathVariable int version) {
        return suites.get(id, version);
    }

    @PostMapping(value = "/suites", consumes = "application/json")
    public CustomSuite.Ref create(java.io.InputStream input) throws java.io.IOException {
        return suites.create(readSuite(input));
    }

    @PostMapping(value = "/suites/{id}/{version}", consumes = "application/json")
    public CustomSuite.Ref revise(@PathVariable UUID id, @PathVariable int version,
                                  java.io.InputStream input) throws java.io.IOException {
        return suites.revise(id, version, readSuite(input));
    }

    private CustomSuite readSuite(java.io.InputStream input) throws java.io.IOException {
        try {
            return CustomSuite.parse(input.readNBytes(CustomSuite.MAX_BYTES + 1));
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, invalid.getMessage());
        }
    }

    public record CustomRun(@NotNull @Pattern(regexp = "LLM_FAKE|LLM_GROQ") String mode, Boolean guarded) {}

    @PostMapping(value = "/suites/{id}/{version}/runs", consumes = "application/json")
    public TestExecutionService.RunReport customRun(@PathVariable UUID id, @PathVariable int version,
            @Valid @RequestBody CustomRun request,
            @RequestHeader(name = "X-Confirm-Groq", defaultValue = "") String confirm) {
        var mode = RunMode.valueOf(request.mode());
        confirmLive(mode, confirm);
        return service.custom(mode, Boolean.TRUE.equals(request.guarded()), id, version, suites.get(id, version));
    }

    @ExceptionHandler(SuiteRepository.Missing.class)
    public ProblemDetail missingVersion() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "Suite version not found.");
    }

    @ExceptionHandler(SuiteRepository.Conflict.class)
    public ProblemDetail staleVersion() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                "A newer version exists. Open it before editing or save your draft as a new suite.");
    }

    @ExceptionHandler(TestExecutionService.GroqBusy.class)
    public ProblemDetail busy() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "A Groq run is already in progress.");
    }

    @ExceptionHandler(TestExecutionService.GroqUnavailable.class)
    public ProblemDetail unavailable() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE,
                "Groq is unavailable. Check GROQ_API_KEY, GROQ_MODEL and execution limits on the server, then restart it. You can still use Fake LLM.");
    }

    @GetMapping("/runs")
    public List<RunSummary> recent(@RequestParam(defaultValue = "20") @Min(1) @Max(RunRepository.MAX_LIMIT) int limit) {
        return history.recent(limit);
    }

    @GetMapping("/runs/{id}")
    public TestExecutionService.RunReport report(@PathVariable UUID id) {
        return history.findById(id).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "No run found for " + id));
    }

    @GetMapping("/runs/compare")
    public RunComparisonService.Comparison compare(@RequestParam MultiValueMap<String, String> parameters) {
        UUID baseline = runId(parameters, "baseline");
        UUID candidate = runId(parameters, "candidate");
        var first = report(baseline);
        return comparisons.compare(first, baseline.equals(candidate) ? first : report(candidate));
    }

    private UUID runId(MultiValueMap<String, String> parameters, String key) {
        List<String> values = parameters.get(key);
        if (values == null || values.size() != 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Provide exactly one " + key + " run ID.");
        }
        String value = values.get(0);
        try {
            UUID id = UUID.fromString(value);
            if (id.toString().equalsIgnoreCase(value)) return id;
        } catch (IllegalArgumentException invalid) {
            // Report malformed and abbreviated UUIDs in the same way.
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Expected a full UUID for " + key + ".");
    }

    @ExceptionHandler({RunComparisonService.AmbiguousScenarioException.class, RunComparisonService.DifferentSuitesException.class})
    public ProblemDetail invalidComparison(RuntimeException error) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, error.getMessage());
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    public ProblemDetail unavailableHistory() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE,
                "Run history is unavailable. Check the database connection and schema.");
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ProblemDetail invalidMode() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
                "Use mode FAULTY, CORRECTED, LLM_FAKE or LLM_GROQ and optional suite COMMAND, NATURAL_LANGUAGE or SECURITY.");
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ProblemDetail invalidBody() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
                "Send one JSON object with mode and optional suite, for example {\"mode\":\"CORRECTED\"}.");
    }
}
