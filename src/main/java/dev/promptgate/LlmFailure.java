package dev.promptgate;

/** Safe to report. Never accept an exception message, provider response or cause. */
public final class LlmFailure extends IllegalStateException {
    public enum Category {
        AUTHENTICATION("Check the server credential and model access."),
        BAD_REQUEST("Provider rejected the request. Check model and JSON configuration."),
        RATE_LIMIT("Provider rate limit reached. Wait before running again."),
        TIMEOUT("Provider request timed out."),
        PROVIDER_OUTAGE("Provider unreachable or temporarily unavailable."),
        MALFORMED_RESPONSE("Provider returned an incomplete or unreadable response."),
        INVALID_MODEL_ACTION("Model output failed BOOK/CANCEL/REJECT validation."),
        UNKNOWN("Unrecognized provider failure.");

        private final String detail;

        Category(String detail) {
            this.detail = detail;
        }

        static Category forHttp(int code) {
            return switch (code) {
                case 400 -> BAD_REQUEST;
                case 401, 403 -> AUTHENTICATION;
                case 408, 504 -> TIMEOUT;
                case 429 -> RATE_LIMIT;
                default -> code >= 500 && code < 600 ? PROVIDER_OUTAGE : UNKNOWN;
            };
        }
    }

    public enum BadRequest {
        JSON_GENERATION("Provider could not produce the requested JSON format."),
        CONTEXT_LIMIT("The request exceeded the provider context limit."),
        MODEL("Check the selected model and its availability."),
        PARAMETERS("Check model parameters and supported options.");

        private final String detail;
        BadRequest(String detail) { this.detail = detail; }
    }

    private final BadRequest reason;
    private final Category category;
    private final Integer httpStatus;

    public LlmFailure(Category category, Integer httpStatus) {
        this(category, httpStatus, null);
    }

    LlmFailure(Category category, Integer httpStatus, BadRequest reason) {
        super(httpStatus == null ? category.detail : "HTTP " + httpStatus);
        this.reason = reason;
        this.category = category;
        this.httpStatus = httpStatus;
    }

    public Category category() {
        return category;
    }

    public String finding() {
        String status = httpStatus == null ? "" : " (HTTP " + httpStatus + ")";
        return category + status + ": " + (reason == null ? category.detail : reason.detail);
    }
}
