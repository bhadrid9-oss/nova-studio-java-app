package app.novastudio.ui;

import javafx.animation.FadeTransition;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.util.Duration;

/** Small, non-blocking notifications stacked in the bottom-right corner. */
public final class Toasts {
    private final StackPane host;
    private final VBox box = new VBox(8);

    public Toasts(StackPane host) {
        this.host = host;
        box.setAlignment(Pos.BOTTOM_RIGHT);
        box.setMouseTransparent(true);
        box.setPadding(new Insets(0, 22, 22, 0));
        StackPane.setAlignment(box, Pos.BOTTOM_RIGHT);
        host.getChildren().add(box);
    }

    public void show(String message) { show(message, false, false); }

    public void success(String message) { show(message, false, true); }

    public void error(String message) { show(message, true, false); }

    private void show(String message, boolean error, boolean success) {
        if (message == null || message.isBlank()) return;
        if (!Platform.isFxApplicationThread()) {
            Platform.runLater(() -> show(message, error, success));
            return;
        }
        Label label = new Label(message);
        label.setWrapText(true);
        label.setMaxWidth(420);
        label.getStyleClass().add("label");
        VBox toast = new VBox(label);
        toast.getStyleClass().add("toast");
        if (error) toast.getStyleClass().add("toast-error");
        if (success) toast.getStyleClass().add("toast-success");
        toast.setOpacity(0);
        box.getChildren().add(toast);
        if (box.getChildren().size() > 4) box.getChildren().removeFirst();

        FadeTransition in = new FadeTransition(Duration.millis(150), toast);
        in.setFromValue(0);
        in.setToValue(1);
        in.play();

        PauseTransition stay = new PauseTransition(Duration.seconds(error ? 6 : 3.5));
        stay.setOnFinished(event -> {
            FadeTransition out = new FadeTransition(Duration.millis(180), toast);
            out.setFromValue(1);
            out.setToValue(0);
            out.setOnFinished(done -> box.getChildren().remove(toast));
            out.play();
        });
        stay.play();
    }
}
