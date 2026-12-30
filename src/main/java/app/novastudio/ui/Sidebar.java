package app.novastudio.ui;

import app.novastudio.bots.AssistantService;
import app.novastudio.bots.Bot;
import app.novastudio.util.Strings;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.MenuItem;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Bot roster: choose a teammate, see its model and live status. */
public final class Sidebar {
    private final VBox root = new VBox(10);
    private final ListView<Bot> list = new ListView<>();
    private final TextField search = new TextField();
    private final Label sandboxStatus = Ui.label("", "dim");
    private final List<Bot> all = new ArrayList<>();

    private Consumer<Bot> onSelect = bot -> {};
    private Consumer<Bot> onDelete = bot -> {};
    private Runnable onNewBot = () -> {};

    public Sidebar(AppContext ctx) {
        root.getStyleClass().add("sidebar");
        root.setPrefWidth(252);
        root.setMinWidth(220);

        Label mark = Ui.label("N", "label");
        mark.setAlignment(Pos.CENTER);
        mark.setMinSize(34, 34);
        mark.setMaxSize(34, 34);
        mark.setStyle("-fx-background-color: linear-gradient(to bottom right, #8B7CFF, #5EEAD4);"
                + " -fx-background-radius: 11; -fx-text-fill: #0B0D12; -fx-font-weight: bold;"
                + " -fx-font-size: 17px;");
        Label name = Ui.label("Nova Studio", "title");
        name.setStyle("-fx-font-size: 15px;");
        Label tagline = Ui.label("local AI teammates", "dim");
        VBox brandText = new VBox(1, name, tagline);
        HBox brand = new HBox(9, mark, brandText);
        brand.setAlignment(Pos.CENTER_LEFT);
        brand.setPadding(new Insets(0, 4, 8, 4));

        Label botsLabel = Ui.label("TEAMMATES", "section-title");
        HBox botsHeader = new HBox(8, botsLabel, Ui.spacer());
        Button add = Ui.button("+", "icon-button");
        add.getStyleClass().add("icon-bright");
        add.setTooltip(Ui.tip("Create a new bot"));
        add.setOnAction(e -> onNewBot.run());
        botsHeader.getChildren().add(add);

        search.setPromptText("Filter teammates…");
        search.textProperty().addListener((obs, old, value) -> applyFilter(value));

        list.getStyleClass().add("bot-list");
        list.setCellFactory(view -> new BotCell());
        list.getSelectionModel().selectedItemProperty().addListener((obs, old, selected) -> {
            if (selected != null) onSelect.accept(selected);
        });
        VBox.setVgrow(list, Priority.ALWAYS);

        Label sandboxTitle = Ui.label("SANDBOX", "section-title");
        sandboxStatus.setText(app.novastudio.sandbox.SandboxFactory.availabilitySummary());
        sandboxStatus.setWrapText(true);
        VBox footer = new VBox(4, sandboxTitle, sandboxStatus);
        footer.setPadding(new Insets(10, 4, 0, 4));

        root.getChildren().addAll(brand, new VBox(6, botsHeader, search), list, footer);
        root.setPadding(new Insets(14, 10, 12, 10));
        refresh(ctx.bots().list(), null);
        if (!all.isEmpty()) list.getSelectionModel().selectFirst();
    }

    public Region root() { return root; }
    public void setOnSelect(Consumer<Bot> action) { if (action != null) this.onSelect = action; }
    public void setOnDelete(Consumer<Bot> action) { if (action != null) this.onDelete = action; }
    public void setOnNewBot(Runnable action) { if (action != null) this.onNewBot = action; }
    public void setSandboxStatus(String text) { sandboxStatus.setText(text); }

    public void refresh(List<Bot> bots, String selectId) {
        all.clear();
        all.addAll(bots);
        applyFilter(search.getText());
        if (selectId != null) {
            all.stream().filter(b -> b.id().equals(selectId)).findFirst()
                    .ifPresent(b -> list.getSelectionModel().select(b));
        }
        if (list.getSelectionModel().isEmpty() && !all.isEmpty()) {
            list.getSelectionModel().selectFirst();
        }
    }

    public void select(Bot bot) {
        if (bot == null) return;
        all.stream().filter(b -> b.id().equals(bot.id())).findFirst().ifPresent(b -> {
            if (!list.getSelectionModel().getSelectedItems().contains(b)) {
                list.getSelectionModel().select(b);
            } else {
                onSelect.accept(b);
            }
        });
    }

    public void refreshStatus() {
        list.refresh();
    }

    private void applyFilter(String query) {
        String q = query == null ? "" : query.trim().toLowerCase(java.util.Locale.ROOT);
        Bot selected = list.getSelectionModel().getSelectedItem();
        list.getItems().setAll(all.stream()
                .filter(b -> q.isEmpty()
                        || b.name().toLowerCase(java.util.Locale.ROOT).contains(q)
                        || b.slug().contains(q)
                        || b.shortModel().toLowerCase(java.util.Locale.ROOT).contains(q))
                .toList());
        if (selected != null && list.getItems().contains(selected)) {
            list.getSelectionModel().select(selected);
        }
    }

    private final class BotCell extends ListCell<Bot> {
        @Override
        protected void updateItem(Bot bot, boolean empty) {
            super.updateItem(bot, empty);
            if (empty || bot == null) {
                setGraphic(null);
                setText(null);
                return;
            }
            Label avatar = Ui.label(Strings.initials(bot.name()), "label");
            avatar.getStyleClass().add("bot-avatar");
            avatar.setStyle("-fx-background-color: " + bot.color() + ";");

            Label name = Ui.label(bot.name(), "label");
            name.setStyle("-fx-font-size: 13px; -fx-font-weight: 600;");
            Label model = Ui.label(bot.shortModel(), "dim");
            model.setStyle("-fx-font-size: 10px;");

            Region dot = new Region();
            dot.setMinSize(7, 7);
            dot.setMaxSize(7, 7);
            AssistantService.BotStatus status = getStatus(bot);
            String color = switch (status) {
                case THINKING -> "#FBBF24";
                case BUILDING -> "#8B7CFF";
                default -> "#4ADE80";
            };
            dot.setStyle("-fx-background-radius: 999; -fx-background-color: " + color + ";");
            dot.setVisible(status != AssistantService.BotStatus.IDLE);

            HBox top = new HBox(7, name, Ui.spacer(), dot);
            top.setAlignment(Pos.CENTER_LEFT);
            VBox text = new VBox(1, top, model);
            HBox.setHgrow(text, Priority.ALWAYS);
            HBox cell = new HBox(9, avatar, text);
            cell.getStyleClass().add("bot-cell");
            cell.setAlignment(Pos.CENTER_LEFT);
            cell.setMaxWidth(Double.MAX_VALUE);

            ContextMenu menu = new ContextMenu();
            MenuItem archive = new MenuItem("Archive and remove…");
            archive.setOnAction(e -> onDelete.accept(bot));
            menu.getItems().add(archive);
            cell.setOnContextMenuRequested(e -> menu.show(cell, e.getScreenX(), e.getScreenY()));

            setGraphic(cell);
            setText(null);
        }

        private AssistantService.BotStatus getStatus(Bot bot) {
            try {
                return statusSupplier.apply(bot);
            } catch (Exception e) {
                return AssistantService.BotStatus.IDLE;
            }
        }
    }

    private java.util.function.Function<Bot, AssistantService.BotStatus> statusSupplier = bot -> AssistantService.BotStatus.IDLE;

    public void setStatusSupplier(java.util.function.Function<Bot, AssistantService.BotStatus> supplier) {
        if (supplier != null) this.statusSupplier = supplier;
    }
}
