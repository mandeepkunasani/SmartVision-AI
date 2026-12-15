import java.sql.*;
import java.util.HashSet;
import java.util.Set;

/**
 * Database access and automatic schema setup.
 * On startup it creates the database and tables if they don't exist,
 * and adds new columns to tables from the Phase 1 version.
 */
public final class Database {

    // db.ssl=true (or SV_DB_SSL=true) is needed for cloud MySQL such as TiDB Cloud.
    private static final String PARAMS =
            ("true".equalsIgnoreCase(Config.get("db.ssl", "false"))
                    ? "?sslMode=REQUIRED"
                    : "?useSSL=false&allowPublicKeyRetrieval=true")
            + "&characterEncoding=UTF-8&useUnicode=true";

    private Database() {}

    private static String serverUrl() {
        return "jdbc:mysql://" + Config.dbHost() + ":" + Config.dbPort() + "/" + PARAMS;
    }

    private static String dbUrl() {
        return "jdbc:mysql://" + Config.dbHost() + ":" + Config.dbPort() + "/" + Config.dbName() + PARAMS;
    }

    public static Connection connect() throws SQLException {
        return DriverManager.getConnection(dbUrl(), Config.dbUser(), Config.dbPass());
    }

    /** Creates the database, tables and any missing columns. Returns true if the DB is ready. */
    public static boolean init() {
        try {
            Class.forName("com.mysql.cj.jdbc.Driver");
        } catch (ClassNotFoundException e) {
            System.out.println("[ERROR] MySQL JDBC driver not found. Put mysql-connector-j-*.jar in the lib/ folder.");
            return false;
        }

        String name = Config.dbName();
        if (!name.matches("[A-Za-z0-9_]+")) {
            System.out.println("[ERROR] db.name may only contain letters, digits and _");
            return false;
        }

        try (Connection c = DriverManager.getConnection(serverUrl(), Config.dbUser(), Config.dbPass());
             Statement s = c.createStatement()) {
            s.executeUpdate("CREATE DATABASE IF NOT EXISTS `" + name + "` CHARACTER SET utf8mb4");
        } catch (SQLException e) {
            System.out.println("[ERROR] Cannot connect to MySQL at " + Config.dbHost() + ":" + Config.dbPort()
                    + " as '" + Config.dbUser() + "': " + e.getMessage());
            System.out.println("   Check that MySQL is running and the user/password in config.properties are right.");
            return false;
        }

        try (Connection c = connect(); Statement s = c.createStatement()) {
            s.executeUpdate("CREATE TABLE IF NOT EXISTS students (" +
                    " id INT AUTO_INCREMENT PRIMARY KEY," +
                    " name VARCHAR(100) NOT NULL," +
                    " reg_no VARCHAR(50) NOT NULL UNIQUE," +
                    " department VARCHAR(100) NULL," +
                    " created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");

            s.executeUpdate("CREATE TABLE IF NOT EXISTS face_descriptors (" +
                    " id INT AUTO_INCREMENT PRIMARY KEY," +
                    " student_id INT NOT NULL," +
                    " descriptor TEXT NOT NULL," +
                    " created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP," +
                    " FOREIGN KEY (student_id) REFERENCES students(id) ON DELETE CASCADE)");

            s.executeUpdate("CREATE TABLE IF NOT EXISTS attendance (" +
                    " id INT AUTO_INCREMENT PRIMARY KEY," +
                    " student_name VARCHAR(100) NOT NULL," +
                    " student_id VARCHAR(50) NOT NULL," +
                    " status VARCHAR(20) NOT NULL DEFAULT 'Present'," +
                    " method VARCHAR(20) NOT NULL DEFAULT 'manual'," +
                    " confidence DOUBLE NULL," +
                    " time_stamp TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");

            s.executeUpdate("CREATE TABLE IF NOT EXISTS face_log (" +
                    " id INT AUTO_INCREMENT PRIMARY KEY," +
                    " face_count INT NOT NULL," +
                    " recognized_count INT NOT NULL DEFAULT 0," +
                    " logged_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");

            // Upgrade tables created by the Phase 1 version
            addColumnIfMissing(c, "attendance", "method", "VARCHAR(20) NOT NULL DEFAULT 'manual'");
            addColumnIfMissing(c, "attendance", "confidence", "DOUBLE NULL");
            addColumnIfMissing(c, "attendance", "time_stamp", "TIMESTAMP DEFAULT CURRENT_TIMESTAMP");
            addColumnIfMissing(c, "face_log", "recognized_count", "INT NOT NULL DEFAULT 0");
            addColumnIfMissing(c, "face_log", "logged_at", "TIMESTAMP DEFAULT CURRENT_TIMESTAMP");

            System.out.println("[OK] Database '" + name + "' ready.");
            return true;
        } catch (SQLException e) {
            System.out.println("[ERROR] Schema setup failed: " + e.getMessage());
            return false;
        }
    }

    private static void addColumnIfMissing(Connection c, String table, String column, String definition)
            throws SQLException {
        Set<String> cols = new HashSet<>();
        try (ResultSet rs = c.getMetaData().getColumns(c.getCatalog(), null, table, null)) {
            while (rs.next()) cols.add(rs.getString("COLUMN_NAME").toLowerCase());
        }
        if (!cols.contains(column.toLowerCase())) {
            try (Statement s = c.createStatement()) {
                s.executeUpdate("ALTER TABLE " + table + " ADD COLUMN " + column + " " + definition);
                System.out.println("   + added column " + table + "." + column);
            }
        }
    }
}
