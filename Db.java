import java.net.URI;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;

/** Connects Bill Shield to the Neon database. The secret link comes from Render, never from the code. */
public class Db {

    static String url, user, pass;

    static {
        try {
            String raw = System.getenv("DATABASE_URL_POOLED");
            if (raw == null || raw.isBlank()) raw = System.getenv("DATABASE_URL");
            if (raw != null && !raw.isBlank()) {
                URI u = new URI(raw.trim());
                String[] login = u.getUserInfo().split(":", 2);
                user = login[0];
                pass = login[1];
                int port = u.getPort() == -1 ? 5432 : u.getPort();
                url = "jdbc:postgresql://" + u.getHost() + ":" + port + u.getPath() + "?sslmode=require";
            }
        } catch (Exception e) {
            System.out.println("DATABASE_URL could not be read.");   // we never print the secret
        }
    }

    /** True when the database link is available (on Render). */
    static boolean enabled() {
        return url != null;
    }

    static Connection get() throws Exception {
        Class.forName("org.postgresql.Driver");
        return DriverManager.getConnection(url, user, pass);
    }

    /** Makes the tables the first time. Safe to run every start. */
    static void init() {
        if (!enabled()) {
            System.out.println("No database link found - using files (local mode).");
            return;
        }
        try (Connection c = get(); Statement s = c.createStatement()) {
            s.execute("CREATE TABLE IF NOT EXISTS users (email TEXT PRIMARY KEY, name TEXT, salt TEXT, hash TEXT)");
            s.execute("CREATE TABLE IF NOT EXISTS sessions (token TEXT PRIMARY KEY, email TEXT NOT NULL)");
            s.execute("CREATE TABLE IF NOT EXISTS resets (email TEXT PRIMARY KEY, code TEXT, expiry BIGINT, tries INT)");
            s.execute("CREATE TABLE IF NOT EXISTS items (email TEXT PRIMARY KEY, json TEXT)");
            s.execute("CREATE TABLE IF NOT EXISTS sent (key TEXT PRIMARY KEY)");
            System.out.println("Database ready.");
        } catch (Exception e) {
            System.out.println("Database problem: " + e.getClass().getSimpleName());
        }
    }
}