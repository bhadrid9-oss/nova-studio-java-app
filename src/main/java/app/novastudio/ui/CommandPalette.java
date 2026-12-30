package app.novastudio.ui;

import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Ctrl+K palette: fuzzy search over commands; Enter runs the highlighted one. */
public final class CommandPalette {
    public record Command(String label, String hint, Runnable action) {}

    private final StackPane host;
    private StackPane overlay;
    private TextField input;
    private ListView<Command> list;
    private List<Command> commands = List.of();

    public CommandPalette(StackPane host) {
        this.host = host;
    }

    public void setCommands(List<Command> commands) {
        this.commands = new ArrayList<>(commands);
        if (overlay != null) filter("");
    }

    public void show() {
        if (overlay != null) { close(); return; }
        overlay = new StackPane();
        overlay.getStyleClass().add("palette-backdrop");
        overlay.setOnMouseClicked(e -> { if (e.getTarget() == overlay) close(); });

        input = new TextField();
        input.setPromptText("Type a command…");
        list = new ListView<>();
        list.setPrefHeight(320);
        list.setMaxWidth(560);
        list.setCellFactory(view -> new javafx.scene.control.ListCell<>() {
            @Override protected void updateItem(Command item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) { setGraphic(null); setText(null); return; }
                Label label = new Label(item.label());
                Label hint = Ui.label(item.hint() == null ? "" : item.hint(), "dim");
                VBox cell = new VBox(1, label, hint);
                cell.getStyleClass().add("palette-item");
                setGraphic(cell);
                setText(null);
            }
        });
        list.setOnMouseClicked(e -> {
            Command selected = list.getSelectionModel().getSelectedItem();
            if (selected != null && e.getClickCount() == 2) run(selected);
        });
        list.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.ENTER) {
                Command selected = list.getSelectionModel().getSelectedItem();
                if (selected != null) run(selected);
                e.consume();
            } else if (e.getCode() == KeyCode.ESCAPE) {
                close();
                e.consume();
            }
        });
        input.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.ESCAPE) { close(); e.consume(); return; }
            if (e.getCode() == KeyCode.DOWN) { list.requestFocus(); list.getSelectionModel().selectFirst(); e.consume(); }
            if (e.getCode() == KeyCode.ENTER) {
                Command selected = list.getSelectionModel().getSelectedItem();
                if (selected == null && !list.getItems().isEmpty()) selected = list.getItems().getFirst();
                if (selected != null) run(selected);
                e.consume();
            }
        });
        input.textProperty().addListener((obs, old, value) -> filter(value));

        VBox palette = new VBox(6, input, list);
        palette.getStyleClass().add("palette");
        palette.setMaxWidth(580);
        palette.setPadding(new Insets(10));
        StackPane.setAlignment(palette, Pos.TOP_CENTER);
        StackPane.setMargin(palette, new Insets(90, 0, 0, 0));
        overlay.getChildren().add(palette);
        host.getChildren().add(overlay);
        Platform.runLater(() -> {
            filter("");
            input.requestFocus();
            list.getSelectionModel().selectFirst();
        });
    }

    public boolean isOpen() { return overlay != null; }

    public void close() {
        if (overlay != null) {
            host.getChildren().remove(overlay);
            overlay = null;
        }
    }

    private void filter(String query) {
        if (list == null) return;
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        List<Command> filtered = commands.stream()
                .filter(c -> q.isEmpty()
                        || c.label().toLowerCase(Locale.ROOT).contains(q)
                        || (c.hint() != null && c.hint().toLowerCase(Locale.ROOT).contains(q)))
                .toList();
        list.setItems(FXCollections.observableArrayList(filtered));
        if (!filtered.isEmpty()) list.getSelectionModel().selectFirst();
    }

    private void run(Command command) {
        close();
        if (command != null && command.action() != null) command.action().run();
    }
}
