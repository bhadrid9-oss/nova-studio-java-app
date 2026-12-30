package app.novastudio;

import app.novastudio.ui.AppContext;
import app.novastudio.ui.MainWindow;
import app.novastudio.ui.Ui;
import javafx.application.Application;
import javafx.scene.Scene;
import javafx.stage.Stage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** JavaFX entry point. All heavy work happens on virtual threads inside services. */
public final class App extends Application {
    private static final Logger log = LoggerFactory.getLogger(App.class);
    private AppContext context;

    @Override
    public void start(Stage stage) {
        try {
            Ui.loadFonts();
            context = AppContext.boot();
        } catch (Exception e) {
            log.error("Cannot boot Nova Studio", e);
            throw new IllegalStateException("Nova Studio could not start: " + e.getMessage(), e);
        }
        MainWindow window = new MainWindow(context, stage);
        Scene scene = new Scene(window.root(), 1320, 840);
        Ui.applyTheme(scene, context.settings());
        stage.setTitle("Nova Studio");
        stage.setScene(scene);
        stage.setMinWidth(1020);
        stage.setMinHeight(640);
        stage.setOnCloseRequest(event -> context.close());
        stage.show();
        window.afterShow();
    }

    @Override
    public void stop() {
        if (context != null) context.close();
    }

    public static void main(String[] args) {
        launch(args);
    }
}
