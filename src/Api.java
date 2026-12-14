import com.sun.net.httpserver.HttpExchange;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.util.*;

/**
 * REST API for SmartVision+.
 * Requests use form-urlencoded bodies; responses are JSON.
 */
public final class Api {

    private static final int DESCRIPTOR_SIZE = 128;
    private static final int MAX_SAMPLES_PER_STUDENT = 30;

    private Api() {}

    // ---------- routing ----------

    public static void handle(HttpExchange ex) throws IOException {
        String path = ex.getRequestURI().getPath();
        String method = ex.getRequestMethod().toUpperCase();
        try {
            switch (method + " " + path) {
                case "GET /api/health":                 health(ex); break;
                case "GET /api/stats":                  stats(ex); break;
                case "GET /api/students":               listStudents(ex); break;
                case "GET /api/students/descriptors":   descriptors(ex); break;
                case "POST /api/students":              enrol(ex); break;
                case "POST /api/students/delete":       deleteStudent(ex); break;
                case "POST /api/attendance/mark":       mark(ex); break;
                case "GET /api/attendance":             listAttendance(ex); break;
                case "GET /api/attendance/export.csv":  exportCsv(ex); break;
                case "POST /api/attendance/delete":     deleteAttendance(ex); break;
                case "POST /api/facelog":               saveFaceLog(ex); break;
                case "GET /api/facelog":                listFaceLog(ex); break;
                case "POST /api/facelog/clear":         clearFaceLog(ex); break;
                default: HttpUtil.error(ex, 404, "No such API route: " + method + " " + path);
            }
        } catch (IllegalArgumentException e) {
            HttpUtil.error(ex, 400, e.getMessage());
        } catch (SQLException e) {
            System.out.println("DB error on " + path + ": " + e.getMessage());
            HttpUtil.error(ex, 500, "Database error: " + e.getMessage());
        } catch (Exception e) {
            e.printStackTrace();
            HttpUtil.error(ex, 500, "Server error: " + e.getMessage());
        }
    }

    // ---------- helpers ----------

    private static String required(Map<String, String> f, String key, int maxLen) {
        String v = f.get(key);
        if (v == null || v.trim().isEmpty()) throw new IllegalArgumentException("Missing field: " + key);
        v = v.trim();
        if (v.length() > maxLen) throw new IllegalArgumentException(key + " is too long (max " + maxLen + ")");
        return v;
    }

    private static String optional(Map<String, String> f, String key, int maxLen) {
        String v = f.get(key);
        if (v == null || v.trim().isEmpty()) return null;
        v = v.trim();
        return v.length() > maxLen ? v.substring(0, maxLen) : v;
    }

    private static String dateParam(Map<String, String> q) {
        String d = q.get("date");
        if (d == null || d.isEmpty()) return null;
        if (!d.matches("\\d{4}-\\d{2}-\\d{2}")) throw new IllegalArgumentException("date must be YYYY-MM-DD");
        return d;
    }

    /** "f,f,...;f,f,..." -> validated list of descriptor strings */
    private static List<String> parseDescriptors(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return out;
        for (String d : raw.split(";")) {
            if (d.trim().isEmpty()) continue;
            String[] parts = d.split(",");
            if (parts.length != DESCRIPTOR_SIZE)
                throw new IllegalArgumentException("Each face sample must have " + DESCRIPTOR_SIZE + " numbers");
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < parts.length; i++) {
                double v;
                try { v = Double.parseDouble(parts[i].trim()); }
                catch (NumberFormatException e) { throw new IllegalArgumentException("Bad number in face sample"); }
                if (Double.isNaN(v) || Double.isInfinite(v)) throw new IllegalArgumentException("Bad number in face sample");
                if (i > 0) b.append(',');
                b.append((float) v);
            }
            out.add(b.toString());
        }
        if (out.size() > MAX_SAMPLES_PER_STUDENT)
            throw new IllegalArgumentException("Too many face samples (max " + MAX_SAMPLES_PER_STUDENT + ")");
        return out;
    }

    // ---------- endpoints ----------

    private static void health(HttpExchange ex) throws IOException {
        boolean ok;
        try (Connection c = Database.connect()) { ok = c.isValid(2); }
        catch (SQLException e) { ok = false; }
        HttpUtil.json(ex, 200, "{\"ok\":true,\"db\":" + ok + "}");
    }

    private static void stats(HttpExchange ex) throws IOException, SQLException {
        try (Connection c = Database.connect(); Statement s = c.createStatement()) {
            int students = scalar(s, "SELECT COUNT(*) FROM students");
            int present = scalar(s, "SELECT COUNT(DISTINCT student_id) FROM attendance " +
                    "WHERE status='Present' AND DATE(time_stamp)=CURDATE()");
            int auto = scalar(s, "SELECT COUNT(*) FROM attendance " +
                    "WHERE method='auto' AND DATE(time_stamp)=CURDATE()");
            int absent = Math.max(0, scalar(s, "SELECT COUNT(*) FROM students st WHERE NOT EXISTS (" +
                    "SELECT 1 FROM attendance a WHERE a.student_id=st.reg_no AND a.status='Present' " +
                    "AND DATE(a.time_stamp)=CURDATE())"));
            HttpUtil.json(ex, 200, "{\"ok\":true,\"students\":" + students + ",\"presentToday\":" + present +
                    ",\"autoToday\":" + auto + ",\"notYetPresent\":" + absent + "}");
        }
    }

    private static int scalar(Statement s, String sql) throws SQLException {
        try (ResultSet rs = s.executeQuery(sql)) { return rs.next() ? rs.getInt(1) : 0; }
    }

    private static void listStudents(HttpExchange ex) throws IOException, SQLException {
        String sql = "SELECT s.id, s.name, s.reg_no, s.department, s.created_at, " +
                "(SELECT COUNT(*) FROM face_descriptors d WHERE d.student_id=s.id) AS samples " +
                "FROM students s ORDER BY s.name";
        StringBuilder b = new StringBuilder("[");
        try (Connection c = Database.connect(); Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            boolean first = true;
            while (rs.next()) {
                if (!first) b.append(',');
                first = false;
                b.append("{\"id\":").append(rs.getInt("id"))
                 .append(",\"name\":").append(HttpUtil.q(rs.getString("name")))
                 .append(",\"reg\":").append(HttpUtil.q(rs.getString("reg_no")))
                 .append(",\"department\":").append(HttpUtil.q(rs.getString("department")))
                 .append(",\"samples\":").append(rs.getInt("samples"))
                 .append(",\"created\":").append(HttpUtil.q(rs.getString("created_at")))
                 .append('}');
            }
        }
        HttpUtil.json(ex, 200, b.append(']').toString());
    }

    /** All enrolled faces, grouped per student, for the in-browser face matcher. */
    private static void descriptors(HttpExchange ex) throws IOException, SQLException {
        String sql = "SELECT s.reg_no, s.name, d.descriptor FROM students s " +
                "JOIN face_descriptors d ON d.student_id=s.id ORDER BY s.reg_no, d.id";
        Map<String, String> names = new LinkedHashMap<>();
        Map<String, List<String>> desc = new LinkedHashMap<>();
        try (Connection c = Database.connect(); Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                String reg = rs.getString("reg_no");
                names.put(reg, rs.getString("name"));
                desc.computeIfAbsent(reg, k -> new ArrayList<>()).add(rs.getString("descriptor"));
            }
        }
        StringBuilder b = new StringBuilder("[");
        boolean first = true;
        for (String reg : names.keySet()) {
            if (!first) b.append(',');
            first = false;
            b.append("{\"reg\":").append(HttpUtil.q(reg))
             .append(",\"name\":").append(HttpUtil.q(names.get(reg)))
             .append(",\"descriptors\":[");
            List<String> list = desc.get(reg);
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) b.append(',');
                b.append('[').append(list.get(i)).append(']');
            }
            b.append("]}");
        }
        HttpUtil.json(ex, 200, b.append(']').toString());
    }

    /** Enrol a new student, or add face samples to an existing one (same register number). */
    private static void enrol(HttpExchange ex) throws IOException, SQLException {
        Map<String, String> f = HttpUtil.parseForm(HttpUtil.readBody(ex));
        String name = required(f, "name", 100);
        String reg = required(f, "reg", 50);
        String dept = optional(f, "department", 100);
        List<String> samples = parseDescriptors(f.get("descriptors"));
        if (samples.isEmpty()) throw new IllegalArgumentException("Capture at least one face sample first");

        try (Connection c = Database.connect()) {
            c.setAutoCommit(false);
            try {
                int id;
                try (PreparedStatement p = c.prepareStatement("SELECT id FROM students WHERE reg_no=?")) {
                    p.setString(1, reg);
                    try (ResultSet rs = p.executeQuery()) { id = rs.next() ? rs.getInt(1) : -1; }
                }
                if (id < 0) {
                    try (PreparedStatement p = c.prepareStatement(
                            "INSERT INTO students (name, reg_no, department) VALUES (?,?,?)",
                            Statement.RETURN_GENERATED_KEYS)) {
                        p.setString(1, name);
                        p.setString(2, reg);
                        p.setString(3, dept);
                        p.executeUpdate();
                        try (ResultSet k = p.getGeneratedKeys()) { k.next(); id = k.getInt(1); }
                    }
                } else {
                    try (PreparedStatement p = c.prepareStatement(
                            "UPDATE students SET name=?, department=COALESCE(?, department) WHERE id=?")) {
                        p.setString(1, name);
                        p.setString(2, dept);
                        p.setInt(3, id);
                        p.executeUpdate();
                    }
                }
                try (PreparedStatement p = c.prepareStatement(
                        "INSERT INTO face_descriptors (student_id, descriptor) VALUES (?,?)")) {
                    for (String d : samples) {
                        p.setInt(1, id);
                        p.setString(2, d);
                        p.addBatch();
                    }
                    p.executeBatch();
                }
                // Keep only the newest samples
                try (PreparedStatement p = c.prepareStatement(
                        "DELETE FROM face_descriptors WHERE student_id=? AND id NOT IN (" +
                        "SELECT id FROM (SELECT id FROM face_descriptors WHERE student_id=? " +
                        "ORDER BY id DESC LIMIT " + MAX_SAMPLES_PER_STUDENT + ") keep)")) {
                    p.setInt(1, id);
                    p.setInt(2, id);
                    p.executeUpdate();
                }
                c.commit();
                HttpUtil.json(ex, 200, "{\"ok\":true,\"id\":" + id + ",\"added\":" + samples.size() + "}");
            } catch (SQLException e) {
                c.rollback();
                throw e;
            }
        }
    }

    private static void deleteStudent(HttpExchange ex) throws IOException, SQLException {
        Map<String, String> f = HttpUtil.parseForm(HttpUtil.readBody(ex));
        String reg = required(f, "reg", 50);
        try (Connection c = Database.connect();
             PreparedStatement p = c.prepareStatement("DELETE FROM students WHERE reg_no=?")) {
            p.setString(1, reg);
            int n = p.executeUpdate();
            HttpUtil.json(ex, 200, "{\"ok\":true,\"deleted\":" + n + "}");
        }
    }

    /**
     * Mark attendance. One row per student per day.
     * method=auto  -> skipped if the student already has a row today.
     * method=manual -> creates today's row or updates its status.
     */
    private static void mark(HttpExchange ex) throws IOException, SQLException {
        Map<String, String> f = HttpUtil.parseForm(HttpUtil.readBody(ex));
        String reg = required(f, "reg", 50);
        String method = "auto".equalsIgnoreCase(f.get("method")) ? "auto" : "manual";
        String status = "Absent".equalsIgnoreCase(f.get("status")) ? "Absent" : "Present";
        Double confidence = null;
        if (f.get("confidence") != null && !f.get("confidence").isEmpty()) {
            try {
                double v = Double.parseDouble(f.get("confidence"));
                if (v >= 0 && v <= 1) confidence = v;
            } catch (NumberFormatException ignored) {}
        }

        try (Connection c = Database.connect()) {
            String name = null;
            try (PreparedStatement p = c.prepareStatement("SELECT name FROM students WHERE reg_no=?")) {
                p.setString(1, reg);
                try (ResultSet rs = p.executeQuery()) { if (rs.next()) name = rs.getString(1); }
            }
            if (name == null) {
                if ("auto".equals(method)) throw new IllegalArgumentException("Student " + reg + " is not enrolled");
                name = required(f, "name", 100);
            }

            Integer todayId = null;
            String todayStatus = null;
            try (PreparedStatement p = c.prepareStatement(
                    "SELECT id, status FROM attendance WHERE student_id=? AND DATE(time_stamp)=CURDATE() " +
                    "ORDER BY id DESC LIMIT 1")) {
                p.setString(1, reg);
                try (ResultSet rs = p.executeQuery()) {
                    if (rs.next()) { todayId = rs.getInt(1); todayStatus = rs.getString(2); }
                }
            }

            String result;
            if (todayId != null && "auto".equals(method)) {
                result = "already";
            } else if (todayId != null) {
                try (PreparedStatement p = c.prepareStatement(
                        "UPDATE attendance SET status=?, method='manual', student_name=? WHERE id=?")) {
                    p.setString(1, status);
                    p.setString(2, name);
                    p.setInt(3, todayId);
                    p.executeUpdate();
                }
                result = status.equals(todayStatus) ? "already" : "updated";
            } else {
                try (PreparedStatement p = c.prepareStatement(
                        "INSERT INTO attendance (student_name, student_id, status, method, confidence) VALUES (?,?,?,?,?)")) {
                    p.setString(1, name);
                    p.setString(2, reg);
                    p.setString(3, status);
                    p.setString(4, method);
                    if (confidence == null) p.setNull(5, Types.DOUBLE); else p.setDouble(5, confidence);
                    p.executeUpdate();
                }
                result = "marked";
            }
            HttpUtil.json(ex, 200, "{\"ok\":true,\"result\":" + HttpUtil.q(result) +
                    ",\"name\":" + HttpUtil.q(name) + ",\"reg\":" + HttpUtil.q(reg) + "}");
        }
    }

    private static List<String[]> attendanceRows(String date) throws SQLException {
        String sql = "SELECT id, student_name, student_id, status, method, confidence, time_stamp FROM attendance " +
                (date != null ? "WHERE DATE(time_stamp)=? " : "") + "ORDER BY time_stamp DESC, id DESC LIMIT 1000";
        List<String[]> rows = new ArrayList<>();
        try (Connection c = Database.connect(); PreparedStatement p = c.prepareStatement(sql)) {
            if (date != null) p.setString(1, date);
            try (ResultSet rs = p.executeQuery()) {
                while (rs.next()) {
                    double conf = rs.getDouble("confidence");
                    String confStr = rs.wasNull() ? null : String.format(Locale.ROOT, "%.2f", conf);
                    rows.add(new String[]{
                            String.valueOf(rs.getInt("id")), rs.getString("student_name"), rs.getString("student_id"),
                            rs.getString("status"), rs.getString("method"), confStr, rs.getString("time_stamp")});
                }
            }
        }
        return rows;
    }

    private static void listAttendance(HttpExchange ex) throws IOException, SQLException {
        List<String[]> rows = attendanceRows(dateParam(HttpUtil.query(ex)));
        StringBuilder b = new StringBuilder("[");
        for (int i = 0; i < rows.size(); i++) {
            String[] r = rows.get(i);
            if (i > 0) b.append(',');
            b.append("{\"id\":").append(r[0])
             .append(",\"name\":").append(HttpUtil.q(r[1]))
             .append(",\"reg\":").append(HttpUtil.q(r[2]))
             .append(",\"status\":").append(HttpUtil.q(r[3]))
             .append(",\"method\":").append(HttpUtil.q(r[4]))
             .append(",\"confidence\":").append(r[5] == null ? "null" : r[5])
             .append(",\"time\":").append(HttpUtil.q(r[6]))
             .append('}');
        }
        HttpUtil.json(ex, 200, b.append(']').toString());
    }

    private static void exportCsv(HttpExchange ex) throws IOException, SQLException {
        String date = dateParam(HttpUtil.query(ex));
        StringBuilder b = new StringBuilder("ID,Name,Register No,Status,Method,Confidence,Time\n");
        for (String[] r : attendanceRows(date)) {
            for (int i = 0; i < r.length; i++) {
                if (i > 0) b.append(',');
                b.append(HttpUtil.csv(r[i]));
            }
            b.append('\n');
        }
        String file = "attendance-" + (date != null ? date : "all") + ".csv";
        ex.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"" + file + "\"");
        HttpUtil.send(ex, 200, "text/csv; charset=utf-8", b.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static void deleteAttendance(HttpExchange ex) throws IOException, SQLException {
        Map<String, String> f = HttpUtil.parseForm(HttpUtil.readBody(ex));
        int id;
        try { id = Integer.parseInt(required(f, "id", 12)); }
        catch (NumberFormatException e) { throw new IllegalArgumentException("id must be a number"); }
        try (Connection c = Database.connect();
             PreparedStatement p = c.prepareStatement("DELETE FROM attendance WHERE id=?")) {
            p.setInt(1, id);
            HttpUtil.json(ex, 200, "{\"ok\":true,\"deleted\":" + p.executeUpdate() + "}");
        }
    }

    private static void saveFaceLog(HttpExchange ex) throws IOException, SQLException {
        Map<String, String> f = HttpUtil.parseForm(HttpUtil.readBody(ex));
        int count, recognized;
        try {
            count = Integer.parseInt(required(f, "count", 6));
            recognized = f.get("recognized") == null ? 0 : Integer.parseInt(f.get("recognized").trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("count must be a number");
        }
        if (count < 0 || recognized < 0) throw new IllegalArgumentException("counts cannot be negative");
        try (Connection c = Database.connect();
             PreparedStatement p = c.prepareStatement("INSERT INTO face_log (face_count, recognized_count) VALUES (?,?)")) {
            p.setInt(1, count);
            p.setInt(2, recognized);
            p.executeUpdate();
        }
        HttpUtil.json(ex, 200, "{\"ok\":true}");
    }

    private static void listFaceLog(HttpExchange ex) throws IOException, SQLException {
        StringBuilder b = new StringBuilder("[");
        try (Connection c = Database.connect(); Statement s = c.createStatement();
             ResultSet rs = s.executeQuery("SELECT id, face_count, recognized_count, logged_at FROM face_log " +
                     "ORDER BY id DESC LIMIT 100")) {
            boolean first = true;
            while (rs.next()) {
                if (!first) b.append(',');
                first = false;
                b.append("{\"id\":").append(rs.getInt(1))
                 .append(",\"faces\":").append(rs.getInt(2))
                 .append(",\"recognized\":").append(rs.getInt(3))
                 .append(",\"time\":").append(HttpUtil.q(rs.getString(4)))
                 .append('}');
            }
        }
        HttpUtil.json(ex, 200, b.append(']').toString());
    }

    private static void clearFaceLog(HttpExchange ex) throws IOException, SQLException {
        try (Connection c = Database.connect(); Statement s = c.createStatement()) {
            int n = s.executeUpdate("DELETE FROM face_log");
            HttpUtil.json(ex, 200, "{\"ok\":true,\"deleted\":" + n + "}");
        }
    }
}
