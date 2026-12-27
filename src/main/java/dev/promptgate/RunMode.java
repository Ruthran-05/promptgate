package dev.promptgate;

/** Public run identifiers. MockAgent.Mode only controls the command simulator. */
public enum RunMode {
    FAULTY(Suite.COMMAND), CORRECTED(Suite.COMMAND),
    LLM_FAKE(Suite.NATURAL_LANGUAGE), LLM_GROQ(Suite.NATURAL_LANGUAGE);

    public enum Suite { COMMAND, NATURAL_LANGUAGE, SECURITY, CUSTOM }

    public boolean supports(Suite selection) {
        return selection == suite || ((selection == Suite.SECURITY || selection == Suite.CUSTOM) && suite == Suite.NATURAL_LANGUAGE);
    }

    private final Suite suite;

    RunMode(Suite suite) {
        this.suite = suite;
    }

    public Suite suite() {
        return suite;
    }
}
