package app.novastudio.util;

import java.util.Optional;

/** Never write API keys or tokens in plain text; implementations must encrypt or delegate to libsecret. */
public interface SecretStore {
    Optional<String> get(String key) throws SecretException;
    void put(String key, String value) throws SecretException;
    void remove(String key) throws SecretException;
    boolean available();
    String backend();
}
