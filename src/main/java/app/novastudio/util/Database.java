package app.novastudio.util;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/** Single SQLite connection guarded by this object; all access is short and synchronous. */
public final class Database implements AutoCloseable {
    private final Connection connection;

    public Database(Path file) {
        try {
            Files.createDirectories(file.getParent());
            Class.forName("org.sqlite.JDBC");
            connection = DriverManager.getConnection("jdbc:sqlite:" + file.toAbsolutePath());
            try (Statement st = connection.createStatement()) {
                st.execute("PRAGMA journal_mode=WAL");
                st.execute("PRAGMA foreign_keys=ON");
                st.execute("PRAGMA busy_timeout=5000");
            }
            migrate();
        } catch (Exception e) {
            throw new IllegalStateException("Cannot open database " + file, e);
        }
    }

    private void migrate() throws SQLException {
        synchronized (this) {
            try (Statement st = connection.createStatement()) {
                st.execute("""
                        CREATE TABLE IF NOT EXISTS bots (
                          id TEXT PRIMARY KEY,
                          name TEXT NOT NULL,
                          slug TEXT NOT NULL UNIQUE,
                          color TEXT NOT NULL,
                          role TEXT NOT NULL DEFAULT '',
                          model TEXT NOT NULL,
                          fallback TEXT NOT NULL DEFAULT '[]',
                          connectors TEXT NOT NULL DEFAULT '[]',
                          cpu_percent INTEGER NOT NULL DEFAULT 70,
                          ram_mb INTEGER NOT NULL DEFAULT 1024,
                          disk_mb INTEGER NOT NULL DEFAULT 2048,
                          network INTEGER NOT NULL DEFAULT 1,
                          auto_approve INTEGER NOT NULL DEFAULT 0,
                          max_steps INTEGER NOT NULL DEFAULT 10,
                          created_at TEXT NOT NULL
                        )
                        """);
                st.execute("""
                        CREATE TABLE IF NOT EXISTS messages (
                          id INTEGER PRIMARY KEY AUTOINCREMENT,
                          bot_id TEXT NOT NULL,
                          role TEXT NOT NULL,
                          content TEXT NOT NULL,
                          created_at TEXT NOT NULL
                        )
                        """);
                st.execute("CREATE INDEX IF NOT EXISTS idx_messages_bot ON messages(bot_id, id)");
                st.execute("""
                        CREATE TABLE IF NOT EXISTS settings (
                          key TEXT PRIMARY KEY,
                          value TEXT NOT NULL
                        )
                        """);
            }
        }
    }

    public synchronized Connection connection() { return connection; }

    public synchronized void exec(String sql) {
        try (Statement st = connection.createStatement()) {
            st.execute(sql);
        } catch (SQLException e) {
            throw new IllegalStateException("SQL failed: " + sql, e);
        }
    }

    public synchronized String queryString(String sql) {
        try (Statement st = connection.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            return rs.next() ? rs.getString(1) : null;
        } catch (SQLException e) {
            return null;
        }
    }

    @Override
    public synchronized void close() {
        try { connection.close(); } catch (SQLException ignored) {}
    }
}
