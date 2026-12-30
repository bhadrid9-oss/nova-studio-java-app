package app.novastudio;

/** Class used by Gradle `run` and the jpackage launcher, kept free of JavaFX startup logic. */
public final class Launcher {
    private Launcher() {}

    public static void main(String[] args) {
        App.main(args);
    }
}
