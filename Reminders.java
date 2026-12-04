import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Saves each user's items and sends reminder emails at 30 days, 1 week and 2 days before expiry. */
public class Reminders {

    static final Path DIR  = Path.of("data");
    static final Path SENT = DIR.resolve("sent.txt");
    static final String[][] FIELDS = {
        {"expiry", "Warranty"}, {"freeService", "Free service"}, {"insurance", "Insurance"}, {"puc", "PUC"}
    };

    static void register(HttpServer server) {
        server.createContext("/api/sync", Reminders::sync);
        server.createContext("/api/items", Reminders::items);
        Thread t = new Thread(() -> {
            while (true) {
                try { checkAll(); } catch (Exception e) { System.out.println("Reminder check problem: " + e); }
                try { Thread.sleep(60L * 60 * 1000); } catch (InterruptedException e) { return; }
            }
        });
        t.setDaemon(true);
        t.start();
    }

    /** The website sends the logged-in user's items here every time they change. */
    static void sync(HttpExchange ex) throws IOException {
        String email = AuthApi.currentEmail(ex);
        if (email == null) { Util.error(ex, 401, "Not logged in."); return; }
        String body = Util.readBody(ex);
        saveItems(email, body);
        Util.json(ex, 200, "{\"ok\":true}");
        new Thread(() -> { try { check(email); } catch (Exception e) { System.out.println("Reminder problem: " + e); } }).start();
    }

    /** Gives the logged-in user their OWN saved items (never anyone else's). */
    static void items(HttpExchange ex) throws IOException {
        String email = AuthApi.currentEmail(ex);
        if (email == null) { Util.error(ex, 401, "Not logged in."); return; }
        String json = loadItems(email);
        Util.json(ex, 200, json == null || json.isBlank() ? "[]" : json);
    }

    // ---------- storing items (database or file) ----------

    static Path fileFor(String email) {
        return DIR.resolve("items_" + email.toLowerCase().replaceAll("[^a-z0-9]", "_") + ".json");
    }

    static void saveItems(String email, String json) throws IOException {
        if (Db.enabled()) {
            try (Connection c = Db.get();
                 PreparedStatement ps = c.prepareStatement(
                         "INSERT INTO items (email, json) VALUES (?, ?) " +
                         "ON CONFLICT (email) DO UPDATE SET json = EXCLUDED.json")) {
                ps.setString(1, email); ps.setString(2, json);
                ps.executeUpdate();
                return;
            } catch (Exception e) { throw new IOException(e); }
        }
        Files.createDirectories(DIR);
        Files.writeString(fileFor(email), json, StandardCharsets.UTF_8);
    }

    static String loadItems(String email) throws IOException {
        if (Db.enabled()) {
            try (Connection c = Db.get();
                 PreparedStatement ps = c.prepareStatement("SELECT json FROM items WHERE email = ?")) {
                ps.setString(1, email);
                try (ResultSet rs = ps.executeQuery()) { return rs.next() ? rs.getString(1) : null; }
            } catch (Exception e) { throw new IOException(e); }
        }
        Path f = fileFor(email);
        return Files.exists(f) ? Files.readString(f, StandardCharsets.UTF_8) : null;
    }

    static List<String> allEmails() throws IOException {
        List<String> out = new ArrayList<>();
        if (Db.enabled()) {
            try (Connection c = Db.get();
                 PreparedStatement ps = c.prepareStatement("SELECT email FROM users");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.add(rs.getString(1));
            } catch (Exception e) { throw new IOException(e); }
            return out;
        }
        List<String> lines = Files.exists(AuthApi.USERS_FILE) ? Files.readAllLines(AuthApi.USERS_FILE) : new ArrayList<>();
        for (String line : lines) {
            String[] p = line.split("\t");
            if (p.length > 0 && !p[0].isBlank()) out.add(p[0]);
        }
        return out;
    }

    // ---------- remembering which reminders were already emailed ----------

    static boolean wasSent(String key) throws IOException {
        if (Db.enabled()) {
            try (Connection c = Db.get();
                 PreparedStatement ps = c.prepareStatement("SELECT 1 FROM sent WHERE key = ?")) {
                ps.setString(1, key);
                try (ResultSet rs = ps.executeQuery()) { return rs.next(); }
            } catch (Exception e) { throw new IOException(e); }
        }
        List<String> sent = Files.exists(SENT) ? Files.readAllLines(SENT) : new ArrayList<>();
        return sent.contains(key);
    }

    static void markSent(List<String> keys) throws IOException {
        if (Db.enabled()) {
            try (Connection c = Db.get();
                 PreparedStatement ps = c.prepareStatement("INSERT INTO sent (key) VALUES (?) ON CONFLICT DO NOTHING")) {
                for (String k : keys) { ps.setString(1, k); ps.executeUpdate(); }
                return;
            } catch (Exception e) { throw new IOException(e); }
        }
        Files.createDirectories(DIR);
        Files.write(SENT, keys, StandardCharsets.UTF_8,
                java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
    }

    // ---------- the reminder check ----------

    static void checkAll() throws IOException {
        for (String email : allEmails()) check(email);
    }

    static synchronized void check(String email) throws IOException {
        String json = loadItems(email);
        if (json == null) return;
        List<String> due = new ArrayList<>();
        List<String> keys = new ArrayList<>();
        LocalDate today = LocalDate.now();

        Matcher obj = Pattern.compile("\\{[^{}]*\\}").matcher(json);
        while (obj.find()) {
            String o = obj.group();
            String name = get(o, "name");
            if (name == null) continue;
            for (String[] fd : FIELDS) {
                String v = get(o, fd[0]);
                if (v == null || v.isBlank()) continue;
                long d;
                try { d = ChronoUnit.DAYS.between(today, LocalDate.parse(v)); } catch (Exception e) { continue; }
                if (d > 30) continue;
                int tier = d <= 2 ? 2 : d <= 7 ? 7 : 30;
                String key = email + "|" + name + "|" + fd[0] + "|" + v + "|" + tier;
                if (wasSent(key)) continue;
                String when = d < 0 ? "expired " + (-d) + " day(s) ago" : d == 0 ? "ends TODAY" : "ends in " + d + " day(s)";
                due.add(name + " - " + fd[1] + " " + when + " (" + v + ")");
                keys.add(key);
            }
        }
        if (due.isEmpty()) return;

        StringBuilder html = new StringBuilder("<div style=\"font-family:Arial,sans-serif\"><h2>Bill Shield reminder</h2><ul>");
        for (String s : due) html.append("<li>").append(Mailer.escape(s)).append("</li>");
        html.append("</ul><p>Please renew them in time.</p></div>");

        String problem = Mailer.send(email, "Bill Shield: " + due.size() + " item(s) need attention", html.toString());
        if (problem == null) {
            System.out.println("Reminder emailed to " + email + ": " + due);
            markSent(keys);
        } else {
            System.out.println("Could not email reminder to " + email + ": " + problem);
            System.out.println("Items due: " + due);
        }
    }

    static String get(String obj, String key) {
        Matcher m = Pattern.compile("\"" + key + "\"\\s*:\\s*\"([^\"]*)\"").matcher(obj);
        return m.find() ? m.group(1) : null;
    }
}