package dev.promptgate;

import com.fasterxml.jackson.annotation.JsonProperty;

/** Shared by detail and history responses. Older runs had no skipped scenarios. */
public interface RunCounts {
    int total();
    int passed();
    int failed();
    int errors();

    @JsonProperty default int planned() { return total(); }
    @JsonProperty default int evaluated() { return passed() + failed(); }
    @JsonProperty default int incomplete() { return total() - evaluated(); }
    @JsonProperty default int skipped() { return incomplete() - errors(); }
}
