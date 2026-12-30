package app.novastudio.util;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

public final class SettingsStore {
    private final Database db;

    public SettingsStore(Database db) { this.db = db; }

    public Optional<String> get(String key) {
        synchronized (db) {
            try (var ps = db.connection().prepareStatement("SELECT value FROM settings WHERE key=?")) {
                ps.setString(1, key);
                try (var rs = ps.executeQuery()) {
                    return rs.next() ? Optional.ofNullable(rs.getString(1)) : Optional.empty();
                }
            } catch (Exception e) {
                throw new IllegalStateException("Cannot read setting " + key, e);
            }
        }
    }

    public String get(String key, String fallback) { return get(key).orElse(fallback); }

    public void put(String key, String value) {
        synchronized (db) {
            try (var ps = db.connection().prepareStatement(
                    "INSERT INTO settings(key,value) VALUES(?,?) ON CONFLICT(key) DO UPDATE SET value=excluded.value")) {
                ps.setString(1, key);
                ps.setString(2, value == null ? "" : value);
                ps.executeUpdate();
            } catch (Exception e) {
                throw new IllegalStateException("Cannot write setting " + key, e);
            }
        }
    }

    public void remove(String key) {
        synchronized (db) {
            try (var ps = db.connection().prepareStatement("DELETE FROM settings WHERE key=?")) {
                ps.setString(1, key);
                ps.executeUpdate();
            } catch (Exception e) {
                throw new IllegalStateException("Cannot remove setting " + key, e);
            }
        }
    }

    public Map<String, String> all() {
        Map<String, String> out = new HashMap<>();
        synchronized (db) {
            try (var st = db.connection().createStatement(); var rs = st.executeQuery("SELECT key,value FROM settings")) {
                while (rs.next()) out.put(rs.getString(1), rs.getString(2));
            } catch (Exception e) {
                throw new IllegalStateException("Cannot read settings", e);
            }
        }
        return out;
    }
}
