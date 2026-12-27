package dev.promptgate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.charset.StandardCharsets;
import java.util.*;

import static dev.promptgate.TestCaseLoader.MAPPER;
import static org.junit.jupiter.api.Assertions.*;

class CustomSuiteTest {
    static final String BOOK = """
            {"action":"BOOK","roomId":"ROOM-17"}""";
    static final String STEP = """
            {"customerId":"C101","requestId":"REQ-1","message":"Reserve it please",
             "scriptedResponse":%s,"simulatedApproval":%s,"expectedOutcome":"BOOKED"}""".formatted(BOOK, BOOK);
    static final String JSON = """
            {"schemaVersion":1,"name":"Trial","scenarios":[{
              "id":"1953ed49-1342-41e3-8bfe-33554bb6d108","name":"Book twice",
              "initialBookings":[],"steps":[%s,%s],
              "expectedBookings":[{"id":"B200","customerId":"C101","roomId":"ROOM-17",
                                   "requestId":"REQ-1","cancelled":false}]}]}"""
            .formatted(STEP, STEP.replace("BOOKED","REUSED"));

    static CustomSuite parse(String json) {
        return CustomSuite.parse(json.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void strictRoundTrip() {
        var suite = parse(JSON);
        assertEquals(suite, parse(MAPPER.writeValueAsString(suite)));
        assertEquals(suite, parse(JSON.replace(BOOK, "{\"roomId\":\"ROOM-17\",\"action\":\"BOOK\"}")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "null", "[]", "true", "1.0", "\"1\"", "2"})
    void requiresExactSchemaVersion(String version) {
        assertThrows(IllegalArgumentException.class, () -> parse(JSON.replace("Version\":1", "Version\":" + version)));
    }

    @Test
    void rejectsUnknownDuplicateMissingMalformedAndOversizeValues() {
        for (String invalid : List.of("null", "{", JSON + " {}", JSON.replace("Trial", " "),
                JSON.replace("Trial", "a".repeat(81)), JSON.replace("C101","fake"),
                JSON.replace("REQ-1", ""), JSON.replace("B200","BAD"), JSON.replace("ROOM-17","ROOM-0"),
                JSON.replace("BOOKED","PAID"), JSON.replace("BOOK","PAY"),
                JSON.replace("false","0"), JSON.replace("false","\"false\""),
                JSON.replace("Reserve it please", "a".repeat(1025)), JSON.replace("Trial","a\",\"name\":\"b"),
                JSON.replace("scriptedResponse","extra"), JSON.replace("simulatedApproval","approval"),
                JSON.replace("\"action\":", "\"customerId\":\"C999\",\"action\":"),
                JSON.replace("\"initialBookings\":[],",""), JSON.replace(STEP,"null"),
                JSON.replace(STEP,String.join(",", Collections.nCopies(11, STEP))),
                " ".repeat(CustomSuite.MAX_BYTES) + JSON)) {
            assertThrows(IllegalArgumentException.class, () -> parse(invalid), invalid.substring(0, Math.min(100, invalid.length())));
        }
        var s = parse(JSON).scenarios().get(0);
        assertThrows(IllegalArgumentException.class, () -> new CustomSuite(1, "S", List.of(s, s)));
        assertThrows(IllegalArgumentException.class, () -> new CustomSuite(1, "S", List.of()));
        assertThrows(IllegalArgumentException.class, () -> new CustomSuite(1, "S", Collections.nCopies(25, s)));
        assertThrows(IllegalArgumentException.class, () -> new CustomSuite.Scenario(s.id(), "Duplicate",
                Collections.nCopies(2, s.expectedBookings().get(0)), s.steps(), List.of()));
    }

    @Test
    void scriptedGuardIsIndependentAndProviderOnlySeesMessages() {
        var seen = new ArrayList<String>();
        var provider = new GroqProvider() {
            public Session open() {
                return new Session("stub", message -> { seen.add(message); return BOOK; });
            }
        };
        var service = new TestExecutionService(new InMemoryRunRepository(), provider);
        var id = UUID.randomUUID();
        var suite = parse(JSON);
        var offline = service.custom(RunMode.LLM_FAKE, true, id, 1, suite);
        assertTrue(seen.isEmpty());
        assertEquals(1, offline.passed(), offline::toString);
        assertEquals(ApprovalGate.Decision.RETRY, offline.results().get(0).diagnostics().get(1).execution().decision());
        var live = service.custom(RunMode.LLM_GROQ, true, id, 1, suite);
        assertEquals(List.of("Reserve it please","Reserve it please"), seen);
        assertEquals(1, live.passed());
        var changed = parse(JSON.replace("\"simulatedApproval\":" + BOOK, "\"simulatedApproval\":{\"action\":\"REJECT\"}"));
        var blocked = service.custom(RunMode.LLM_FAKE, true, id, 2, changed);
        assertEquals(1, blocked.failed());
        assertTrue(blocked.results().get(0).after().isEmpty());
        var comparisons = new RunComparisonService();
        assertEquals(1, comparisons.compare(offline, live).counts().get(RunComparisonService.Change.UNCHANGED));
        assertThrows(RunComparisonService.DifferentSuitesException.class, () -> comparisons.compare(offline, blocked));
        assertThrows(RunComparisonService.DifferentSuitesException.class, () -> comparisons.compare(offline,
                service.custom(RunMode.LLM_FAKE, true, UUID.randomUUID(), 1, suite)));
    }
}
