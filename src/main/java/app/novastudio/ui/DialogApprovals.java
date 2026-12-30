package app.novastudio.ui;

import app.novastudio.connectors.ApprovalService;
import javafx.application.Platform;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Shows a blocking confirmation on the JavaFX thread while the worker thread
 * waits. A timeout counts as a refusal so an abandoned dialog never grants a
 * destructive action.
 */
public final class DialogApprovals implements ApprovalService {
    private static final Logger log = LoggerFactory.getLogger(DialogApprovals.class);

    @Override
    public boolean approve(String title, String detail) {
        if (Platform.isFxApplicationThread()) return show(title, detail);
        CompletableFuture<Boolean> answer = new CompletableFuture<>();
        Platform.runLater(() -> answer.complete(show(title, detail)));
        try {
            return answer.get(5, TimeUnit.MINUTES);
        } catch (Exception e) {
            return false;
        }
    }

    private boolean show(String title, String detail) {
        Alert alert = new Alert(Alert.AlertType.CONFIRMATION);
        alert.setTitle("Nova Studio — confirmation");
        alert.setHeaderText(title);
        TextArea body = new TextArea(detail == null ? "" : detail);
        body.setEditable(false);
        body.setWrapText(true);
        body.setPrefRowCount(8);
        body.setMaxWidth(Double.MAX_VALUE);
        alert.getDialogPane().setContent(body);
        ButtonType allow = new ButtonType("Allow once", ButtonBar.ButtonData.OK_DONE);
        ButtonType deny = new ButtonType("Deny", ButtonBar.ButtonData.CANCEL_CLOSE);
        alert.getButtonTypes().setAll(deny, allow);
        if (alert.getDialogPane().lookup(".header-panel") != null) {
            javafx.scene.Node label = alert.getDialogPane().lookup(".header-panel");
            label.setStyle("-fx-font-size: 14px;");
        }
        return alert.showAndWait().filter(allow::equals).isPresent();
    }

    public static void info(String title, String message) {
        Alert alert = new Alert(Alert.AlertType.INFORMATION);
        alert.setTitle("Nova Studio");
        alert.setHeaderText(title);
        alert.setContentText(message);
        alert.showAndWait();
    }

    public static boolean confirm(String title, String message) {
        Alert alert = new Alert(Alert.AlertType.CONFIRMATION);
        alert.setTitle("Nova Studio");
        alert.setHeaderText(title);
        alert.setContentText(message);
        return alert.showAndWait().filter(ButtonType.OK::equals).isPresent();
    }

    public static void error(String title, Throwable error) {
        log.error("{}: {}", title, error == null ? "Unknown error" : error.getMessage(), error);
        Alert alert = new Alert(Alert.AlertType.ERROR);
        alert.setTitle("Nova Studio");
        alert.setHeaderText(title);
        alert.setContentText(error == null ? "Unknown error"
                : (error.getMessage() == null ? error.toString() : error.getMessage()));
        alert.showAndWait();
    }

    static Label muted(String text) {
        Label label = new Label(text);
        label.getStyleClass().add("muted");
        return label;
    }
}
