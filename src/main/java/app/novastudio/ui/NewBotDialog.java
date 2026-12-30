package app.novastudio.ui;

import app.novastudio.bots.Bot;
import app.novastudio.models.ModelInfo;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.VBox;

import java.util.List;
import java.util.function.Consumer;

/** "New teammate" dialog. Model choices come from what Ollama actually has. */
public final class NewBotDialog {
    public record Result(String name, String role, String model) {}

    private NewBotDialog() {}

    public static void show(AppContext ctx, List<String> modelChoices, Consumer<Result> onCreate) {
        Dialog<Result> dialog = new Dialog<>();
        dialog.setTitle("New teammate");
        dialog.setHeaderText("Create a bot with its own workspace, charter and memory");
        ButtonType create = new ButtonType("Create", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.CANCEL, create);

        TextField name = new TextField("Nova");
        name.setPromptText("Name, e.g. Researcher");
        TextArea role = new TextArea("You are a careful teammate. Understand the goal, make a short plan, then execute one step at a time.");
        role.setPrefRowCount(4);
        role.setWrapText(true);
        ComboBox<String> model = new ComboBox<>();
        model.getItems().addAll(modelChoices);
        if (!modelChoices.isEmpty()) model.getSelectionModel().selectFirst();
        model.setEditable(true);
        model.setMaxWidth(Double.MAX_VALUE);

        VBox content = new VBox(10,
                labeled("Name", name),
                labeled("Mission (goes into agents.md)", role),
                labeled("Model (Ollama tag, or remote spec like nvidia:meta/llama-3.1-8b-instruct, google:gemini-3.8-flash)", model));
        content.setPrefWidth(480);
        content.setPadding(new Insets(10));
        dialog.getDialogPane().setContent(content);

        dialog.setResultConverter(button -> button == create
                ? new Result(name.getText().trim(), role.getText().trim(), String.valueOf(model.getValue()))
                : null);
        dialog.showAndWait().ifPresent(result -> {
            if (result.name().isBlank()) result = new Result("Nova " + System.currentTimeMillis() % 100, result.role(), result.model());
            onCreate.accept(result);
        });
    }

    private static VBox labeled(String title, javafx.scene.Node field) {
        Label label = Ui.label(title, "dim");
        VBox box = new VBox(4, label, field);
        if (field instanceof javafx.scene.layout.Region region) region.setMaxWidth(Double.MAX_VALUE);
        return box;
    }

    /** Reads installed models on a virtual thread, then shows the dialog on FX. */
    public static void showAsync(AppContext ctx, Consumer<Result> onCreate) {
        Thread.ofVirtual().start(() -> {
            List<String> choices;
            try {
                choices = ctx.modelManager().installed().stream().map(ModelInfo::name).sorted().toList();
            } catch (Exception e) {
                choices = List.of(ctx.settings().defaultModel());
            }
            if (choices.isEmpty()) choices = List.of(ctx.settings().defaultModel());
            List<String> finalChoices = choices;
            Platform.runLater(() -> show(ctx, finalChoices, onCreate));
        });
    }
}
