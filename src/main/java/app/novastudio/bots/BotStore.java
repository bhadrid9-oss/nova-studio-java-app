package app.novastudio.bots;

import app.novastudio.models.ChatMessage;
import app.novastudio.util.Database;
import app.novastudio.util.Json;
import com.fasterxml.jackson.core.type.TypeReference;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public final class BotStore {
    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {};

    private final Database db;

    public BotStore(Database db) { this.db = db; }

    public synchronized List<Bot> list() {
        List<Bot> bots = new ArrayList<>();
        try (var ps = db.connection().prepareStatement("SELECT * FROM bots ORDER BY created_at ASC");
             var rs = ps.executeQuery()) {
            while (rs.next()) bots.add(map(rs));
        } catch (Exception e) {
            throw new IllegalStateException("Cannot list bots", e);
        }
        return bots;
    }

    public synchronized Optional<Bot> get(String id) {
        try (var ps = db.connection().prepareStatement("SELECT * FROM bots WHERE id=?")) {
            ps.setString(1, id);
            try (var rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(map(rs)) : Optional.empty();
            }
        } catch (Exception e) {
            throw new IllegalStateException("Cannot read bot " + id, e);
        }
    }

    /** Returns a slug that does not collide with another bot. */
    public synchronized String uniqueSlug(String base, String excludingBotId) {
        String root = (base == null || base.isBlank()) ? "bot" : base;
        String candidate = root;
        int n = 2;
        while (slugTaken(candidate, excludingBotId)) {
            candidate = root + "-" + n++;
        }
        return candidate;
    }

    private boolean slugTaken(String slug, String excludingBotId) {
        try (var ps = db.connection().prepareStatement("SELECT id FROM bots WHERE slug=?")) {
            ps.setString(1, slug);
            try (var rs = ps.executeQuery()) {
                if (!rs.next()) return false;
                String id = rs.getString(1);
                return excludingBotId == null || !id.equals(excludingBotId);
            }
        } catch (Exception e) {
            return false;
        }
    }

    public synchronized void save(Bot bot) {
        try (PreparedStatement ps = db.connection().prepareStatement("""
                INSERT INTO bots(id,name,slug,color,role,model,fallback,connectors,cpu_percent,ram_mb,disk_mb,
                                 network,auto_approve,max_steps,created_at)
                VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                ON CONFLICT(id) DO UPDATE SET
                  name=excluded.name, slug=excluded.slug, color=excluded.color, role=excluded.role,
                  model=excluded.model, fallback=excluded.fallback, connectors=excluded.connectors,
                  cpu_percent=excluded.cpu_percent, ram_mb=excluded.ram_mb, disk_mb=excluded.disk_mb,
                  network=excluded.network, auto_approve=excluded.auto_approve, max_steps=excluded.max_steps
                """)) {
            ps.setString(1, bot.id());
            ps.setString(2, bot.name());
            ps.setString(3, bot.slug());
            ps.setString(4, bot.color());
            ps.setString(5, bot.role());
            ps.setString(6, bot.model());
            ps.setString(7, Json.write(bot.fallbackChain()));
            ps.setString(8, Json.write(bot.connectors()));
            ps.setInt(9, bot.cpuPercent());
            ps.setInt(10, bot.ramMb());
            ps.setInt(11, bot.diskMb());
            ps.setInt(12, bot.networkEnabled() ? 1 : 0);
            ps.setInt(13, bot.autoApprove() ? 1 : 0);
            ps.setInt(14, bot.maxSteps());
            ps.setString(15, bot.createdAt().toString());
            ps.executeUpdate();
        } catch (Exception e) {
            throw new IllegalStateException("Cannot save bot " + bot.name(), e);
        }
    }

    public synchronized void delete(String id) {
        try (var ps = db.connection().prepareStatement("DELETE FROM bots WHERE id=?")) {
            ps.setString(1, id);
            ps.executeUpdate();
        } catch (Exception e) {
            throw new IllegalStateException("Cannot delete bot " + id, e);
        }
        try (var ps = db.connection().prepareStatement("DELETE FROM messages WHERE bot_id=?")) {
            ps.setString(1, id);
            ps.executeUpdate();
        } catch (Exception e) {
            throw new IllegalStateException("Cannot delete messages for " + id, e);
        }
    }

    public synchronized void appendMessage(String botId, ChatMessage message) {
        try (var ps = db.connection().prepareStatement(
                "INSERT INTO messages(bot_id,role,content,created_at) VALUES(?,?,?,?)")) {
            ps.setString(1, botId);
            ps.setString(2, message.role());
            ps.setString(3, message.content());
            ps.setString(4, Instant.now().toString());
            ps.executeUpdate();
        } catch (Exception e) {
            throw new IllegalStateException("Cannot append message", e);
        }
    }

    public synchronized List<ChatMessage> recentMessages(String botId, int limit) {
        List<ChatMessage> out = new ArrayList<>();
        try (var ps = db.connection().prepareStatement("""
                SELECT role, content FROM messages WHERE bot_id=? AND role IN ('user','assistant')
                ORDER BY id DESC LIMIT ?
                """)) {
            ps.setString(1, botId);
            ps.setInt(2, Math.max(1, limit));
            try (var rs = ps.executeQuery()) {
                while (rs.next()) out.addFirst(new ChatMessage(rs.getString(1), rs.getString(2), null));
            }
        } catch (Exception e) {
            throw new IllegalStateException("Cannot load messages", e);
        }
        return out;
    }

    public synchronized void clearMessages(String botId) {
        try (var ps = db.connection().prepareStatement("DELETE FROM messages WHERE bot_id=?")) {
            ps.setString(1, botId);
            ps.executeUpdate();
        } catch (Exception e) {
            throw new IllegalStateException("Cannot clear messages", e);
        }
    }

    private static Bot map(ResultSet rs) throws Exception {
        List<String> fallback;
        List<String> connectors;
        try {
            fallback = Json.MAPPER.readValue(rs.getString("fallback"), STRING_LIST);
        } catch (Exception e) {
            fallback = List.of();
        }
        try {
            connectors = Json.MAPPER.readValue(rs.getString("connectors"), STRING_LIST);
        } catch (Exception e) {
            connectors = List.of();
        }
        Instant created;
        try {
            created = Instant.parse(rs.getString("created_at"));
        } catch (Exception e) {
            created = Instant.now();
        }
        return new Bot(
                rs.getString("id"),
                rs.getString("name"),
                rs.getString("slug"),
                rs.getString("color"),
                rs.getString("role"),
                rs.getString("model"),
                fallback,
                connectors,
                rs.getInt("cpu_percent"),
                rs.getInt("ram_mb"),
                rs.getInt("disk_mb"),
                rs.getInt("network") != 0,
                rs.getInt("auto_approve") != 0,
                rs.getInt("max_steps"),
                created);
    }
}
