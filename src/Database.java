import java.sql.*;
import java.util.HashSet;
import java.util.Set;

/** MySQL connection and schema setup. Everything is created automatically on first start. */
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

    private static final String[] TABLES = {
        // ---- College profile (single row, id = 1) ----
        "CREATE TABLE IF NOT EXISTS college (" +
        " id INT PRIMARY KEY," +
        " name VARCHAR(200) NOT NULL," +
        " short_name VARCHAR(50) NULL," +
        " code VARCHAR(50) NULL," +
        " university VARCHAR(200) NULL," +
        " address VARCHAR(300) NULL," +
        " city VARCHAR(100) NULL," +
        " phone VARCHAR(30) NULL," +
        " email VARCHAR(150) NULL," +
        " website VARCHAR(150) NULL," +
        " academic_year VARCHAR(20) NULL," +
        " current_semester VARCHAR(20) NULL," +
        " min_attendance INT NOT NULL DEFAULT 75," +
        " periods_per_day INT NOT NULL DEFAULT 7)",

        "CREATE TABLE IF NOT EXISTS departments (" +
        " id INT AUTO_INCREMENT PRIMARY KEY," +
        " code VARCHAR(20) NOT NULL UNIQUE," +
        " name VARCHAR(150) NOT NULL," +
        " hod_faculty_id INT NULL," +
        " created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)",

        "CREATE TABLE IF NOT EXISTS faculty (" +
        " id INT AUTO_INCREMENT PRIMARY KEY," +
        " emp_id VARCHAR(50) NOT NULL UNIQUE," +
        " name VARCHAR(100) NOT NULL," +
        " dept_id INT NULL," +
        " designation VARCHAR(100) NULL," +
        " email VARCHAR(150) NULL," +
        " phone VARCHAR(30) NULL," +
        " qualification VARCHAR(150) NULL," +
        " joined_on DATE NULL," +
        " created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)",

        // role: admin | faculty | student ; status: active | pending | disabled
        "CREATE TABLE IF NOT EXISTS users (" +
        " id INT AUTO_INCREMENT PRIMARY KEY," +
        " username VARCHAR(150) NOT NULL UNIQUE," +
        " password_hash VARCHAR(255) NOT NULL," +
        " role VARCHAR(20) NOT NULL," +
        " status VARCHAR(20) NOT NULL DEFAULT 'active'," +
        " name VARCHAR(100) NOT NULL," +
        " email VARCHAR(150) NULL," +
        " faculty_id INT NULL," +
        " student_id INT NULL," +
        " must_change_password TINYINT(1) NOT NULL DEFAULT 0," +
        " last_login TIMESTAMP NULL," +
        " created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)",

        "CREATE TABLE IF NOT EXISTS auth_sessions (" +
        " token VARCHAR(64) PRIMARY KEY," +
        " user_id INT NOT NULL," +
        " expires_at TIMESTAMP NOT NULL," +
        " created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)",

        "CREATE TABLE IF NOT EXISTS students (" +
        " id INT AUTO_INCREMENT PRIMARY KEY," +
        " name VARCHAR(100) NOT NULL," +
        " reg_no VARCHAR(50) NOT NULL UNIQUE," +
        " department VARCHAR(100) NULL," +
        " created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)",

        "CREATE TABLE IF NOT EXISTS face_descriptors (" +
        " id INT AUTO_INCREMENT PRIMARY KEY," +
        " student_id INT NOT NULL," +
        " descriptor TEXT NOT NULL," +
        " created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)",

        // A subject taught to one class (department + year + optional section)
        "CREATE TABLE IF NOT EXISTS subjects (" +
        " id INT AUTO_INCREMENT PRIMARY KEY," +
        " code VARCHAR(30) NOT NULL," +
        " name VARCHAR(150) NOT NULL," +
        " dept_id INT NOT NULL," +
        " year INT NOT NULL," +
        " section VARCHAR(10) NULL," +
        " semester VARCHAR(20) NULL," +
        " faculty_id INT NULL," +
        " credits INT NULL," +
        " type VARCHAR(20) NOT NULL DEFAULT 'Theory'," +
        " created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)",

        // One class period taken by a faculty member
        "CREATE TABLE IF NOT EXISTS class_sessions (" +
        " id INT AUTO_INCREMENT PRIMARY KEY," +
        " subject_id INT NOT NULL," +
        " faculty_id INT NULL," +
        " session_date DATE NOT NULL," +
        " period INT NOT NULL," +
        " topic VARCHAR(200) NULL," +
        " status VARCHAR(20) NOT NULL DEFAULT 'open'," +
        " started_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP," +
        " closed_at TIMESTAMP NULL)",

        "CREATE TABLE IF NOT EXISTS attendance (" +
        " id INT AUTO_INCREMENT PRIMARY KEY," +
        " student_name VARCHAR(100) NOT NULL," +
        " student_id VARCHAR(50) NOT NULL," +
        " status VARCHAR(20) NOT NULL DEFAULT 'Present'," +
        " method VARCHAR(20) NOT NULL DEFAULT 'manual'," +
        " confidence DOUBLE NULL," +
        " time_stamp TIMESTAMP DEFAULT CURRENT_TIMESTAMP)",

        "CREATE TABLE IF NOT EXISTS face_log (" +
        " id INT AUTO_INCREMENT PRIMARY KEY," +
        " face_count INT NOT NULL," +
        " recognized_count INT NOT NULL DEFAULT 0," +
        " logged_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)",
    };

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
            for (String sql : TABLES) s.executeUpdate(sql);

            // Upgrade tables created by older versions
            addColumnIfMissing(c, "attendance", "method", "VARCHAR(20) NOT NULL DEFAULT 'manual'");
            addColumnIfMissing(c, "attendance", "confidence", "DOUBLE NULL");
            addColumnIfMissing(c, "attendance", "time_stamp", "TIMESTAMP DEFAULT CURRENT_TIMESTAMP");
            addColumnIfMissing(c, "attendance", "session_id", "INT NULL");
            addColumnIfMissing(c, "attendance", "subject_id", "INT NULL");
            addColumnIfMissing(c, "attendance", "marked_by", "INT NULL");
            addColumnIfMissing(c, "face_log", "recognized_count", "INT NOT NULL DEFAULT 0");
            addColumnIfMissing(c, "face_log", "logged_at", "TIMESTAMP DEFAULT CURRENT_TIMESTAMP");
            addColumnIfMissing(c, "students", "dept_id", "INT NULL");
            addColumnIfMissing(c, "students", "year", "INT NULL");
            addColumnIfMissing(c, "students", "section", "VARCHAR(10) NULL");
            addColumnIfMissing(c, "students", "batch", "VARCHAR(20) NULL");
            addColumnIfMissing(c, "students", "email", "VARCHAR(150) NULL");
            addColumnIfMissing(c, "students", "phone", "VARCHAR(30) NULL");
            addColumnIfMissing(c, "students", "parent_phone", "VARCHAR(30) NULL");
            addColumnIfMissing(c, "students", "gender", "VARCHAR(10) NULL");

            seedDefaults(c);
            System.out.println("[OK] Database '" + name + "' ready.");
            return true;
        } catch (SQLException e) {
            System.out.println("[ERROR] Schema setup failed: " + e.getMessage());
            return false;
        }
    }

    /** College row and common departments, so a fresh install is usable straight away. */
    private static void seedDefaults(Connection c) throws SQLException {
        try (Statement s = c.createStatement()) {
            if (scalar(s, "SELECT COUNT(*) FROM college") == 0) {
                try (PreparedStatement p = c.prepareStatement(
                        "INSERT INTO college (id, name, short_name, code, university, city, academic_year, current_semester)" +
                        " VALUES (1,?,?,?,?,?,?,?)")) {
                    p.setString(1, "SRM Institute of Science and Technology");
                    p.setString(2, "SRMIST");
                    p.setString(3, "SRM-KTR");
                    p.setString(4, "SRM Institute of Science and Technology (Deemed University)");
                    p.setString(5, "Chennai");
                    p.setString(6, "2026-27");
                    p.setString(7, "Odd");
                    p.executeUpdate();
                }
            }
            if (scalar(s, "SELECT COUNT(*) FROM departments") == 0) {
                String[][] depts = {
                    {"CSE", "Computer Science and Engineering"},
                    {"AIML", "CSE (Artificial Intelligence and Machine Learning)"},
                    {"IT", "Information Technology"},
                    {"ECE", "Electronics and Communication Engineering"},
                    {"EEE", "Electrical and Electronics Engineering"},
                    {"MECH", "Mechanical Engineering"},
                    {"CIVIL", "Civil Engineering"},
                };
                try (PreparedStatement p = c.prepareStatement("INSERT INTO departments (code, name) VALUES (?,?)")) {
                    for (String[] d : depts) { p.setString(1, d[0]); p.setString(2, d[1]); p.addBatch(); }
                    p.executeBatch();
                }
            }
        }
    }

    public static int scalar(Statement s, String sql) throws SQLException {
        try (ResultSet rs = s.executeQuery(sql)) { return rs.next() ? rs.getInt(1) : 0; }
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
