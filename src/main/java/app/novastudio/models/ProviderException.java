package app.novastudio.models;

import java.util.Locale;

public class ProviderException extends Exception {
    public enum FailureKind {
        QUOTA, RATE_LIMIT, AUTH, NETWORK, MODEL_MISSING, SERVER, CANCELLED, INVALID_RESPONSE, UNKNOWN;

        public boolean switchable() {
            return this != CANCELLED && this != UNKNOWN;
        }
    }

    private final FailureKind kind;
    private final int statusCode;

    public ProviderException(FailureKind kind, String message, int statusCode, Throwable cause) {
        super(message, cause);
        this.kind = kind;
        this.statusCode = statusCode;
    }

    public ProviderException(FailureKind kind, String message) {
        this(kind, message, -1, null);
    }

    public FailureKind kind() { return kind; }
    public int statusCode() { return statusCode; }
    public boolean switchable() { return kind.switchable(); }

    public static ProviderException network(Throwable e) {
        return new ProviderException(FailureKind.NETWORK, "Network error: " + e.getMessage(), -1, e);
    }

    public static ProviderException cancelled() {
        return new ProviderException(FailureKind.CANCELLED, "Stopped by user");
    }

    /**
     * Map HTTP status and provider bodies to failure kinds. Credit/quota and
     * rate-limit responses are exactly what the fallback chain is designed for.
     */
    public static ProviderException classify(int status, String body) {
        String lower = body == null ? "" : body.toLowerCase(Locale.ROOT);
        FailureKind kind;
        if (status == 402 || lower.contains("insufficient_quota") || lower.contains("insufficient quota")
                || lower.contains("credit balance") || lower.contains("out of credits")
                || lower.contains("billing") || lower.contains("quota exceeded")) {
            kind = FailureKind.QUOTA;
        } else if (status == 429 || lower.contains("rate limit") || lower.contains("too many requests")) {
            kind = FailureKind.RATE_LIMIT;
        } else if (status == 401 || status == 403 || lower.contains("invalid api key") || lower.contains("unauthorized")) {
            kind = FailureKind.AUTH;
        } else if (status == 404 || lower.contains("model") && lower.contains("not found")
                || lower.contains("unknown model") || lower.contains("try pulling")) {
            kind = FailureKind.MODEL_MISSING;
        } else if (status >= 500) {
            kind = FailureKind.SERVER;
        } else {
            kind = FailureKind.UNKNOWN;
        }
        String message = "HTTP " + status + ": " + trim(body);
        return new ProviderException(kind, message, status, null);
    }

    private static String trim(String body) {
        if (body == null) return "";
        String oneLine = body.replaceAll("\\s+", " ").trim();
        return oneLine.length() > 280 ? oneLine.substring(0, 277) + "…" : oneLine;
    }
}
