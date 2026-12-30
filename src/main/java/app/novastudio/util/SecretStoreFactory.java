package app.novastudio.util;

/** Chooses libsecret when present, with an encrypted-file fallback in all cases. */
public final class SecretStoreFactory {
    private SecretStoreFactory() {}

    public static SecretStore create(AppPaths paths, EncryptedFileSecretStore.PassphraseSupplier passphrase) {
        EncryptedFileSecretStore encrypted = new EncryptedFileSecretStore(paths.secrets(), passphrase);
        if (ProcessRunner.onPath("secret-tool")) {
            return new CompositeSecretStore(new SecretToolStore(), encrypted);
        }
        return encrypted;
    }

    /** Minimum viable store for tests and headless tools. */
    public static SecretStore encryptedOnly(AppPaths paths, char[] passphrase) {
        return new EncryptedFileSecretStore(paths.secrets(), () -> passphrase);
    }
}
