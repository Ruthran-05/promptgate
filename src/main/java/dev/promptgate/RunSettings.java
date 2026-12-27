package dev.promptgate;

import dev.promptgate.RunMode.Suite;

public record RunSettings(boolean guarded, boolean simulateInjection, String benchmarkVersion, CustomSuite.Ref custom) {
    static RunSettings legacy(Suite suite) {
        return new RunSettings(false, false, suite == Suite.SECURITY ? "SECURITY_V1" : null, null);
    }

    static RunSettings current(RunMode mode, Suite suite, boolean guarded, boolean simulateInjection) {
        if (suite == Suite.CUSTOM || !mode.supports(suite) || (guarded && suite == Suite.COMMAND)
                || (simulateInjection && (mode != RunMode.LLM_FAKE || suite != Suite.SECURITY))) {
            throw new IllegalArgumentException("Incompatible mode, suite or execution settings");
        }
        return new RunSettings(guarded, simulateInjection, suite == Suite.SECURITY ? "SECURITY_V2" : null, null);
    }
}
