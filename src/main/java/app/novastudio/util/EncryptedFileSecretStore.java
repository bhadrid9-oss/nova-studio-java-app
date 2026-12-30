package app.novastudio.util;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * AES-GCM encrypted file keyed by a user passphrase. Used when libsecret is
 * unavailable. The passphrase is never stored; the file holds
 * magic, iteration count, salt, IV and ciphertext.
 */
public final class EncryptedFileSecretStore implements SecretStore {
    private static final byte[] MAGIC = {'N', 'V', 'S', '1'};
    private static final int ITERATIONS = 210_000;
    private static final int SALT_BYTES = 16;
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final Path file;
    private final PassphraseSupplier passphraseSupplier;
    private final SecureRandom random = new SecureRandom();
    private Map<String, String> cache;
    private boolean dirty;

    public EncryptedFileSecretStore(Path file, PassphraseSupplier passphraseSupplier) {
        this.file = file;
        this.passphraseSupplier = passphraseSupplier;
    }

    @Override
    public synchronized Optional<String> get(String key) throws SecretException {
        load();
        return Optional.ofNullable(cache.get(key));
    }

    @Override
    public synchronized void put(String key, String value) throws SecretException {
        if (value == null) throw new SecretException("Refusing to store a null secret");
        load();
        cache.put(key, value);
        dirty = true;
        flush();
    }

    @Override
    public synchronized void remove(String key) throws SecretException {
        load();
        if (cache.remove(key) != null) {
            dirty = true;
            flush();
        }
    }

    @Override public boolean available() { return passphraseSupplier != null; }
    @Override public String backend() { return "AES-GCM file (passphrase)"; }

    private void load() throws SecretException {
        if (cache != null) return;
        cache = new LinkedHashMap<>();
        if (!Files.exists(file)) return;
        try {
            byte[] all = Files.readAllBytes(file);
            try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(all))) {
                byte[] magic = new byte[4];
                in.readFully(magic);
                if (!java.util.Arrays.equals(magic, MAGIC)) throw new SecretException("Unrecognized secrets file");
                int iterations = in.readInt();
                byte[] salt = new byte[SALT_BYTES];
                byte[] iv = new byte[IV_BYTES];
                in.readFully(salt);
                in.readFully(iv);
                byte[] cipherText = in.readAllBytes();
                char[] pass = requirePassphrase();
                byte[] key = deriveKey(pass, salt, iterations);
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_BITS, iv));
                byte[] plain = cipher.doFinal(cipherText);
                String json = new String(plain, StandardCharsets.UTF_8);
                @SuppressWarnings("unchecked")
                Map<String, String> map = Json.MAPPER.readValue(json, Map.class);
                cache.putAll(map);
            }
        } catch (SecretException e) {
            throw e;
        } catch (Exception e) {
            throw new SecretException("Cannot decrypt " + file + " (wrong passphrase?)", e);
        }
    }

    private void flush() throws SecretException {
        try {
            char[] pass = requirePassphrase();
            byte[] salt = new byte[SALT_BYTES];
            byte[] iv = new byte[IV_BYTES];
            random.nextBytes(salt);
            random.nextBytes(iv);
            byte[] key = deriveKey(pass, salt, ITERATIONS);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_BITS, iv));
            byte[] cipherText = cipher.doFinal(Json.write(cache).getBytes(StandardCharsets.UTF_8));

            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            try (DataOutputStream out = new DataOutputStream(bos)) {
                out.write(MAGIC);
                out.writeInt(ITERATIONS);
                out.write(salt);
                out.write(iv);
                out.write(cipherText);
            }
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.deleteIfExists(tmp);
            Files.createFile(tmp);
            try {
                Files.setPosixFilePermissions(tmp, PosixFilePermissions.fromString("rw-------"));
            } catch (UnsupportedOperationException ignored) {}
            Files.write(tmp, bos.toByteArray());
            Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            dirty = false;
        } catch (SecretException e) {
            throw e;
        } catch (Exception e) {
            throw new SecretException("Cannot encrypt secrets file", e);
        }
    }

    private char[] requirePassphrase() throws SecretException {
        if (passphraseSupplier == null) {
            throw new SecretException("No libsecret available and no passphrase supplied. "
                    + "Set NOVA_PASSPHRASE or configure a passphrase in Settings.");
        }
        char[] pass = passphraseSupplier.passphrase();
        if (pass == null || pass.length == 0) throw new SecretException("Empty passphrase");
        return pass;
    }

    private static byte[] deriveKey(char[] passphrase, byte[] salt, int iterations) throws Exception {
        PBEKeySpec spec = new PBEKeySpec(passphrase, salt, iterations, 256);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } finally {
            spec.clearPassword();
        }
    }

    public interface PassphraseSupplier {
        char[] passphrase() throws SecretException;
    }
}
