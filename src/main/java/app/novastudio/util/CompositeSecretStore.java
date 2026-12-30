package app.novastudio.util;

import java.util.Optional;

/**
 * Tries libsecret first, and transparently falls back to the encrypted file
 * store when the desktop keyring is unavailable or rejects an operation.
 */
public final class CompositeSecretStore implements SecretStore {
    private final SecretStore primary;
    private final SecretStore fallback;

    public CompositeSecretStore(SecretStore primary, SecretStore fallback) {
        this.primary = primary;
        this.fallback = fallback;
    }

    @Override
    public Optional<String> get(String key) throws SecretException {
        SecretException first = null;
        if (primary.available()) {
            try {
                Optional<String> value = primary.get(key);
                if (value.isPresent()) return value;
            } catch (SecretException e) {
                first = e;
            }
        }
        if (fallback.available()) {
            try {
                return fallback.get(key);
            } catch (SecretException e) {
                if (first != null) throw new SecretException(first.getMessage() + "; fallback: " + e.getMessage(), e);
                throw e;
            }
        }
        if (first != null) throw first;
        throw new SecretException("No secret store available (libsecret and encrypted fallback both unavailable)");
    }

    @Override
    public void put(String key, String value) throws SecretException {
        SecretException first = null;
        if (primary.available()) {
            try {
                primary.put(key, value);
                return;
            } catch (SecretException e) {
                first = e;
            }
        }
        if (fallback.available()) {
            try {
                fallback.put(key, value);
                return;
            } catch (SecretException e) {
                if (first != null) throw new SecretException(first.getMessage() + "; fallback: " + e.getMessage(), e);
                throw e;
            }
        }
        if (first != null) throw first;
        throw new SecretException("No secret store available (libsecret and encrypted fallback both unavailable)");
    }

    @Override
    public void remove(String key) throws SecretException {
        SecretException first = null;
        if (primary.available()) {
            try {
                primary.remove(key);
                return;
            } catch (SecretException e) {
                first = e;
            }
        }
        if (fallback.available()) {
            try {
                fallback.remove(key);
                return;
            } catch (SecretException e) {
                if (first != null) throw new SecretException(first.getMessage() + "; fallback: " + e.getMessage(), e);
                throw e;
            }
        }
        if (first != null) throw first;
        throw new SecretException("No secret store available (libsecret and encrypted fallback both unavailable)");
    }

    @Override
    public boolean available() { return primary.available() || fallback.available(); }

    @Override
    public String backend() { return primary.available() ? primary.backend() + " + encrypted fallback" : fallback.backend(); }
}
