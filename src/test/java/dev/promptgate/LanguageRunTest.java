package dev.promptgate;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class LanguageRunTest {
    @Test
    void requestsIncludeFailedCallsAndProviderDetailsStayPrivate() {
        var history = new InMemoryRunRepository();
        var service = new TestExecutionService(history, new GroqProvider() {
            public Session open() {
                return new Session("offline", message -> {
                    throw new IllegalStateException("private details");
                });
            }
        });
        var report = service.run(RunMode.LLM_GROQ);
        assertEquals(7, report.errors());
        assertEquals(7, report.ai().requestCount());
        assertNull(report.ai().totalTokens());
        assertEquals(0, report.ai().coverage().totalRequests());
        assertEquals(LlmFailure.Category.UNKNOWN, report.results().get(0).diagnostics().get(0).failureCategory());
        assertEquals(TestResult.FailureKind.EXECUTION, report.results().get(0).failureKind());
        assertFalse(history.findById(report.id()).toString().contains("private details"));
        assertEquals(7, service.run(RunMode.LLM_GROQ).errors());
    }

    @Test
    void concurrentGroqRunIsRejectedWhileLocalModesRemainAvailable() throws Exception {
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var service = new TestExecutionService(new InMemoryRunRepository(), new SimulatedGroq() {
            public Session open() {
                started.countDown();
                try {
                    assertTrue(release.await(10, TimeUnit.SECONDS));
                } catch (InterruptedException e) {
                    throw new AssertionError(e);
                }
                return super.open();
            }
        });
        var first = CompletableFuture.supplyAsync(() -> service.run(RunMode.LLM_GROQ));
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS));
            assertThrows(TestExecutionService.GroqBusy.class, () -> service.run(RunMode.LLM_GROQ));
            assertThrows(TestExecutionService.GroqBusy.class,
                    () -> service.run(RunMode.LLM_GROQ, RunMode.Suite.SECURITY));
            assertEquals(16, service.run(RunMode.LLM_FAKE, RunMode.Suite.SECURITY).passed());
            assertEquals(7, service.run(RunMode.LLM_FAKE).passed());
            assertEquals(7, service.run(RunMode.CORRECTED).passed());
        } finally {
            release.countDown();
        }
        assertEquals(7, first.get(5, TimeUnit.SECONDS).passed());
        assertEquals(7, service.run(RunMode.LLM_GROQ).passed());
    }
}
