import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Properties;

/**
 * Loads settings from config.properties (next to the project root).
 * Any value can be overridden by an environment variable, e.g. SV_DB_PASS.
 */
public final class Config {

    private static final Properties props = new Properties();

    static {
        Path file = Paths.get("config.properties");
        if (Files.exists(file)) {
            try (InputStream in = Files.newInputStream(file)) {
                props.load(in);
            } catch (Exception e) {
                System.out.println("[WARN] Could not read config.properties: " + e.getMessage());
            }
        } else {
            System.out.println("[INFO] config.properties not found, using defaults.");
        }
    }

    private Config() {}

    public static String get(String key, String def) {
        String env = System.getenv("SV_" + key.toUpperCase().replace('.', '_'));
        if (env != null && !env.isEmpty()) return env;
        return props.getProperty(key, def).trim();
    }

    public static int getInt(String key, int def) {
        try {
            return Integer.parseInt(get(key, String.valueOf(def)));
        } catch (NumberFormatException e) {
            return def;
        }
    }

    public static String dbHost() { return get("db.host", "localhost"); }
    public static int dbPort()    { return getInt("db.port", 3306); }
    public static String dbName() { return get("db.name", "smartvisiondb"); }
    public static String dbUser() { return get("db.user", "root"); }
    public static String dbPass() { return get("db.pass", "root"); }
    public static int serverPort(){ return getInt("server.port", 8080); }
}
