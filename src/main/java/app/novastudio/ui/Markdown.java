package app.novastudio.ui;

import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.scene.text.Text;
import javafx.scene.text.TextFlow;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deliberately small Markdown subset: headings, lists, quotes, fenced code and
 * inline code/bold/italic. It never interprets HTML.
 */
public final class Markdown {
    private static final Pattern INLINE = Pattern.compile("(`[^`]+`|\\*\\*[^*]+\\*\\*|\\*[^*]+\\*)");

    private Markdown() {}

    public static Node render(String markdown) {
        VBox root = new VBox(6);
        if (markdown == null || markdown.isBlank()) return root;
        String[] lines = markdown.replace("\r\n", "\n").split("\n", -1);
        List<String> paragraph = new ArrayList<>();
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (line.stripLeading().startsWith("```")) {
                flushParagraph(root, paragraph);
                String language = line.strip().substring(3).trim();
                StringBuilder code = new StringBuilder();
                i++;
                while (i < lines.length && !lines[i].stripLeading().startsWith("```")) {
                    code.append(lines[i]).append('\n');
                    i++;
                }
                root.getChildren().add(codeBlock(language, code.toString().stripTrailing()));
                continue;
            }
            if (line.isBlank()) {
                flushParagraph(root, paragraph);
                continue;
            }
            String trimmed = line.stripLeading();
            int hashes = headingDepth(trimmed);
            if (hashes > 0) {
                flushParagraph(root, paragraph);
                String text = trimmed.substring(hashes).trim();
                Label heading = new Label(text);
                heading.setWrapText(true);
                heading.getStyleClass().add(hashes == 1 ? "markdown-h1" : hashes == 2 ? "markdown-h2" : "markdown-h3");
                root.getChildren().add(heading);
                continue;
            }
            if (trimmed.startsWith("> ")) {
                flushParagraph(root, paragraph);
                TextFlow quote = inline(trimmed.substring(2));
                quote.getStyleClass().add("markdown-quote");
                root.getChildren().add(quote);
                continue;
            }
            if (trimmed.matches("^[-*+]\\s+.*")) {
                flushParagraph(root, paragraph);
                HBox row = new HBox(8);
                Label bullet = new Label("•");
                bullet.getStyleClass().add("accent-text");
                TextFlow content = inline(trimmed.replaceFirst("^[-*+]\\s+", ""));
                HBox.setHgrow(content, Priority.ALWAYS);
                row.getChildren().addAll(bullet, content);
                root.getChildren().add(row);
                continue;
            }
            paragraph.add(line);
        }
        flushParagraph(root, paragraph);
        return root;
    }

    private static int headingDepth(String line) {
        int n = 0;
        while (n < line.length() && line.charAt(n) == '#') n++;
        return (n >= 1 && n <= 3 && n < line.length() && line.charAt(n) == ' ') ? n : 0;
    }

    private static void flushParagraph(VBox root, List<String> lines) {
        if (lines.isEmpty()) return;
        String text = String.join("\n", lines);
        lines.clear();
        TextFlow flow = inline(text);
        flow.getStyleClass().add("message-text");
        root.getChildren().add(flow);
    }

    private static TextFlow inline(String text) {
        TextFlow flow = new TextFlow();
        flow.setLineSpacing(2);
        Matcher matcher = INLINE.matcher(text);
        int last = 0;
        while (matcher.find()) {
            if (matcher.start() > last) flow.getChildren().add(plain(text.substring(last, matcher.start())));
            String token = matcher.group();
            if (token.startsWith("`") && token.endsWith("`") && token.length() > 2) {
                Text code = new Text(token.substring(1, token.length() - 1));
                code.getStyleClass().add("inline-code");
                flow.getChildren().add(code);
            } else if (token.startsWith("**") && token.endsWith("**") && token.length() > 4) {
                Text bold = new Text(token.substring(2, token.length() - 2));
                bold.getStyleClass().add("message-text");
                bold.setStyle("-fx-font-weight: bold;");
                flow.getChildren().add(bold);
            } else if (token.length() > 2) {
                Text italic = new Text(token.substring(1, token.length() - 1));
                italic.getStyleClass().add("message-text");
                italic.setStyle("-fx-font-style: italic;");
                flow.getChildren().add(italic);
            } else {
                flow.getChildren().add(plain(token));
            }
            last = matcher.end();
        }
        if (last < text.length()) flow.getChildren().add(plain(text.substring(last)));
        return flow;
    }

    private static Text plain(String text) {
        Text t = new Text(text);
        t.getStyleClass().add("message-text");
        return t;
    }

    private static Node codeBlock(String language, String code) {
        VBox block = new VBox();
        block.getStyleClass().add("code-block");
        HBox header = new HBox(8);
        header.getStyleClass().add("code-header");
        Label lang = new Label(language == null || language.isBlank() ? "code" : language);
        lang.getStyleClass().add("code-label");
        javafx.scene.control.Button copy = new javafx.scene.control.Button("Copy");
        copy.getStyleClass().addAll("icon-button", "code-label");
        copy.setOnAction(e -> {
            javafx.scene.input.ClipboardContent content = new javafx.scene.input.ClipboardContent();
            content.putString(code);
            javafx.scene.input.Clipboard.getSystemClipboard().setContent(content);
        });
        header.getChildren().addAll(lang, Ui.spacer(), copy);
        javafx.scene.control.TextArea area = new javafx.scene.control.TextArea(code);
        area.getStyleClass().add("code-text");
        area.setEditable(false);
        area.setWrapText(false);
        area.setPrefRowCount(Math.min(18, Math.max(3, code.split("\n", -1).length)));
        block.getChildren().addAll(header, area);
        return block;
    }
}
