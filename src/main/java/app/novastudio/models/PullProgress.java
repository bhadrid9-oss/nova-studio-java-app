package app.novastudio.models;

public record PullProgress(String status, long completed, long total, boolean done, String error) {
    public static PullProgress starting(String model) {
        return new PullProgress("starting " + model, 0, 0, false, null);
    }

    public double percent() {
        if (total <= 0) return -1;
        return Math.max(0, Math.min(1, completed / (double) total));
    }

    public String human() {
        if (error != null) return error;
        if (total > 0) {
            return String.format("%s — %.1f / %.1f GB", status,
                    completed / 1073741824.0, total / 1073741824.0);
        }
        return status;
    }
}
