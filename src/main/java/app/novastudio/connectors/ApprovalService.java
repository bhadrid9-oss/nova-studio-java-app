package app.novastudio.connectors;

@FunctionalInterface
public interface ApprovalService {
    /** Blocking confirmation, shown on the JavaFX thread by the UI implementation. */
    boolean approve(String title, String detail);

    static ApprovalService denyAll() { return (title, detail) -> false; }
}
