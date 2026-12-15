import com.sun.net.httpserver.HttpExchange;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.util.*;

/**
 * REST API for SmartVision+.
 * Requests use form-urlencoded bodies; responses are JSON.
 * Roles: admin (runs the college), faculty (takes attendance), student (views own attendance).
 */
public final class Api {

    private static final int DESCRIPTOR_SIZE = 128;
    private static final int MAX_SAMPLES_PER_STUDENT = 30;

    private Api() {}

    // =====================================================================
    // Routing
    // =====================================================================

    public static void handle(HttpExchange ex) throws IOException {
        String path = ex.getRequestURI().getPath();
        String method = ex.getRequestMethod().toUpperCase();
        String route = method + " " + path;

        if (route.equals("GET /api/health")) { health(ex); return; }

        try (Connection c = Database.connect()) {
            Map<String, String> q = HttpUtil.query(ex);
            Map<String, String> f = "POST".equals(method) ? HttpUtil.parseForm(HttpUtil.readBody(ex)) : q;
            switch (route) {
                // --- public ---
                case "GET /api/public/info":            publicInfo(ex, c); break;
                case "POST /api/auth/login":            login(ex, c, f); break;
                case "POST /api/auth/signup":           signup(ex, c, f); break;
                // --- any signed-in user ---
                case "GET /api/auth/me":                me(ex, c); break;
                case "POST /api/auth/logout":           logout(ex, c); break;
                case "POST /api/auth/password":         changePassword(ex, c, f); break;
                case "GET /api/me/attendance":          myAttendance(ex, c); break;
                // --- college & departments ---
                case "GET /api/college":                getCollege(ex, c); break;
                case "POST /api/college":               saveCollege(ex, c, f); break;
                case "GET /api/departments":            listDepartments(ex, c); break;
                case "POST /api/departments":           saveDepartment(ex, c, f); break;
                case "POST /api/departments/delete":    deleteDepartment(ex, c, f); break;
                // --- faculty & accounts ---
                case "GET /api/faculty":                listFaculty(ex, c); break;
                case "POST /api/faculty":               saveFaculty(ex, c, f); break;
                case "POST /api/faculty/delete":        deleteFaculty(ex, c, f); break;
                case "GET /api/users":                  listUsers(ex, c, q); break;
                case "POST /api/users/approve":         setUserStatus(ex, c, f, "active"); break;
                case "POST /api/users/disable":         setUserStatus(ex, c, f, "disabled"); break;
                case "POST /api/users/reject":          rejectUser(ex, c, f); break;
                case "POST /api/users/role":            setUserRole(ex, c, f); break;
                case "POST /api/users/reset-password":  resetPassword(ex, c, f); break;
                // --- students ---
                case "GET /api/students":               listStudents(ex, c, q); break;
                case "GET /api/students/descriptors":   descriptors(ex, c, q); break;
                case "POST /api/students":              saveStudent(ex, c, f); break;
                case "POST /api/students/delete":       deleteStudent(ex, c, f); break;
                case "POST /api/students/clear-faces":  clearFaces(ex, c, f); break;
                // --- subjects ---
                case "GET /api/subjects":               listSubjects(ex, c, q); break;
                case "POST /api/subjects":              saveSubject(ex, c, f); break;
                case "POST /api/subjects/delete":       deleteSubject(ex, c, f); break;
                // --- class sessions & attendance ---
                case "POST /api/sessions/start":        startSession(ex, c, f); break;
                case "GET /api/sessions":               listSessions(ex, c, q); break;
                case "GET /api/sessions/roster":        roster(ex, c, q); break;
                case "POST /api/sessions/close":        closeSession(ex, c, f); break;
                case "POST /api/sessions/reopen":       reopenSession(ex, c, f); break;
                case "POST /api/sessions/delete":       deleteSession(ex, c, f); break;
                case "POST /api/attendance/mark":       mark(ex, c, f); break;
                // --- reports & dashboard ---
                case "GET /api/dashboard":              dashboard(ex, c); break;
                case "GET /api/reports/students":       reportStudents(ex, c, q); break;
                case "GET /api/reports/subjects":       reportSubjects(ex, c, q); break;
                case "GET /api/reports/export.csv":     exportCsv(ex, c, q); break;
                // --- headcount snapshots ---
                case "POST /api/facelog":               saveFaceLog(ex, c, f); break;
                case "GET /api/facelog":                listFaceLog(ex, c); break;
                case "POST /api/facelog/clear":         clearFaceLog(ex, c); break;
                default: HttpUtil.error(ex, 404, "No such API route: " + route);
            }
        } catch (Auth.Denied e) {
            HttpUtil.error(ex, e.code, e.getMessage());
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

    // =====================================================================
    // Small helpers
    // =====================================================================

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

    private static Integer optInt(Map<String, String> f, String key) {
        String v = f.get(key);
        if (v == null || v.trim().isEmpty()) return null;
        try { return Integer.parseInt(v.trim()); }
        catch (NumberFormatException e) { throw new IllegalArgumentException(key + " must be a number"); }
    }

    private static int reqInt(Map<String, String> f, String key) {
        Integer v = optInt(f, key);
        if (v == null) throw new IllegalArgumentException("Missing field: " + key);
        return v;
    }

    private static String dateParam(Map<String, String> q, String key) {
        String d = q.get(key);
        if (d == null || d.isEmpty()) return null;
        if (!d.matches("\\d{4}-\\d{2}-\\d{2}")) throw new IllegalArgumentException(key + " must be YYYY-MM-DD");
        return d;
    }

    private static void bind(PreparedStatement p, Object... params) throws SQLException {
        for (int i = 0; i < params.length; i++) {
            Object v = params[i];
            if (v == null) p.setNull(i + 1, Types.VARCHAR);
            else if (v instanceof Integer) p.setInt(i + 1, (Integer) v);
            else if (v instanceof Double) p.setDouble(i + 1, (Double) v);
            else p.setString(i + 1, v.toString());
        }
    }

    static String rows(Connection c, String sql, Object... params) throws SQLException {
        try (PreparedStatement p = c.prepareStatement(sql)) {
            bind(p, params);
            try (ResultSet rs = p.executeQuery()) { return Json.rows(rs); }
        }
    }

    static String one(Connection c, String sql, Object... params) throws SQLException {
        try (PreparedStatement p = c.prepareStatement(sql)) {
            bind(p, params);
            try (ResultSet rs = p.executeQuery()) { return Json.one(rs); }
        }
    }

    static int exec(Connection c, String sql, Object... params) throws SQLException {
        try (PreparedStatement p = c.prepareStatement(sql)) {
            bind(p, params);
            return p.executeUpdate();
        }
    }

    static int insert(Connection c, String sql, Object... params) throws SQLException {
        try (PreparedStatement p = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            bind(p, params);
            p.executeUpdate();
            try (ResultSet k = p.getGeneratedKeys()) { return k.next() ? k.getInt(1) : -1; }
        }
    }

    static Integer intValue(Connection c, String sql, Object... params) throws SQLException {
        try (PreparedStatement p = c.prepareStatement(sql)) {
            bind(p, params);
            try (ResultSet rs = p.executeQuery()) {
                if (!rs.next()) return null;
                int v = rs.getInt(1);
                return rs.wasNull() ? null : v;
            }
        }
    }

    static String strValue(Connection c, String sql, Object... params) throws SQLException {
        try (PreparedStatement p = c.prepareStatement(sql)) {
            bind(p, params);
            try (ResultSet rs = p.executeQuery()) { return rs.next() ? rs.getString(1) : null; }
        }
    }

    private static void ok(HttpExchange ex) throws IOException { HttpUtil.json(ex, 200, "{\"ok\":true}"); }

    private static String userJson(Auth.User u) {
        return Json.obj().put("id", u.id).put("username", u.username).put("role", u.role).put("name", u.name)
                .put("email", u.email).put("facultyId", u.facultyId).put("studentId", u.studentId)
                .put("mustChangePassword", u.mustChangePassword).toString();
    }

    private static int minAttendance(Connection c) throws SQLException {
        Integer v = intValue(c, "SELECT min_attendance FROM college WHERE id=1");
        return v == null ? 75 : v;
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

    // =====================================================================
    // Public & auth
    // =====================================================================

    private static void health(HttpExchange ex) throws IOException {
        boolean ok;
        try (Connection c = Database.connect()) { ok = c.isValid(2); }
        catch (SQLException e) { ok = false; }
        HttpUtil.json(ex, 200, "{\"ok\":true,\"db\":" + ok + "}");
    }

    /** What the login/signup pages need before anyone signs in. */
    private static void publicInfo(HttpExchange ex, Connection c) throws IOException, SQLException {
        int users = intValue(c, "SELECT COUNT(*) FROM users");
        String college = one(c, "SELECT name, short_name AS shortName, code, university, city, academic_year AS academicYear " +
                "FROM college WHERE id=1");
        String depts = rows(c, "SELECT id, code, name FROM departments ORDER BY code");
        HttpUtil.json(ex, 200, Json.obj().put("ok", true).put("setupNeeded", users == 0)
                .put("demo", Demo.enabled()).raw("college", college).raw("departments", depts).toString());
    }

    private static void login(HttpExchange ex, Connection c, Map<String, String> f) throws IOException, SQLException {
        String username = required(f, "username", 150).toLowerCase(Locale.ROOT);
        String password = required(f, "password", 100);
        Integer id = null;
        String hash = null, status = null;
        try (PreparedStatement p = c.prepareStatement("SELECT id, password_hash, status FROM users WHERE LOWER(username)=?")) {
            p.setString(1, username);
            try (ResultSet rs = p.executeQuery()) {
                if (rs.next()) { id = rs.getInt(1); hash = rs.getString(2); status = rs.getString(3); }
            }
        }
        if (id == null || !Auth.verify(password, hash)) throw new IllegalArgumentException("Wrong username or password");
        if ("pending".equals(status))
            throw new IllegalArgumentException("Your account is waiting for admin approval");
        if (!"active".equals(status)) throw new IllegalArgumentException("Your account has been disabled. Contact the admin");
        String token = Auth.newSession(c, id);
        Auth.setSessionCookie(ex, token);
        HttpUtil.json(ex, 200, Json.obj().put("ok", true).raw("user", userJson(Auth.load(c, id))).toString());
    }

    /**
     * Faculty self-signup. The very first account on a fresh install becomes the admin and is active at once;
     * every later signup is a faculty account that waits for an admin to approve it.
     */
    private static void signup(HttpExchange ex, Connection c, Map<String, String> f) throws IOException, SQLException {
        String name = required(f, "name", 100);
        String email = required(f, "email", 150).toLowerCase(Locale.ROOT);
        if (!email.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) throw new IllegalArgumentException("Enter a valid email address");
        String password = required(f, "password", 100);
        Auth.checkPasswordStrength(password);
        String empId = required(f, "empId", 50);
        Integer deptId = optInt(f, "deptId");
        String designation = optional(f, "designation", 100);
        String phone = optional(f, "phone", 30);

        if (intValue(c, "SELECT COUNT(*) FROM users WHERE LOWER(username)=?", email) > 0)
            throw new IllegalArgumentException("An account with this email already exists");
        if (intValue(c, "SELECT COUNT(*) FROM faculty WHERE emp_id=?", empId) > 0)
            throw new IllegalArgumentException("Employee ID " + empId + " is already registered");

        boolean first = intValue(c, "SELECT COUNT(*) FROM users") == 0;
        c.setAutoCommit(false);
        try {
            int facultyId = insert(c, "INSERT INTO faculty (emp_id, name, dept_id, designation, email, phone, joined_on) " +
                    "VALUES (?,?,?,?,?,?,CURDATE())", empId, name, deptId, designation, email, phone);
            int userId = insert(c, "INSERT INTO users (username, password_hash, role, status, name, email, faculty_id) " +
                    "VALUES (?,?,?,?,?,?,?)", email, Auth.hash(password), first ? "admin" : "faculty",
                    first ? "active" : "pending", name, email, facultyId);
            if (first) {
                String college = optional(f, "collegeName", 200);
                if (college != null) exec(c, "UPDATE college SET name=? WHERE id=1", college);
            }
            c.commit();
            if (first) {
                Auth.setSessionCookie(ex, Auth.newSession(c, userId));
                HttpUtil.json(ex, 200, Json.obj().put("ok", true).put("status", "active")
                        .raw("user", userJson(Auth.load(c, userId))).toString());
            } else {
                HttpUtil.json(ex, 200, Json.obj().put("ok", true).put("status", "pending").toString());
            }
        } catch (SQLException e) {
            c.rollback();
            throw e;
        } finally {
            c.setAutoCommit(true);
        }
    }

    private static void me(HttpExchange ex, Connection c) throws IOException, SQLException {
        Auth.User u = Auth.require(ex, c);
        int pending = u.isAdmin() ? intValue(c, "SELECT COUNT(*) FROM users WHERE status='pending'") : 0;
        String extra = "null";
        if (u.studentId != null) {
            extra = one(c, "SELECT s.id, s.name, s.reg_no AS reg, s.year, s.section, s.batch, s.email, s.phone, " +
                    "d.code AS deptCode, d.name AS deptName FROM students s LEFT JOIN departments d ON d.id=s.dept_id WHERE s.id=?",
                    u.studentId);
        } else if (u.facultyId != null) {
            extra = one(c, "SELECT f.id, f.emp_id AS empId, f.name, f.designation, f.email, f.phone, f.dept_id AS deptId, " +
                    "d.code AS deptCode, d.name AS deptName FROM faculty f LEFT JOIN departments d ON d.id=f.dept_id WHERE f.id=?",
                    u.facultyId);
        }
        String college = one(c, "SELECT name, short_name AS shortName, code, city, academic_year AS academicYear, " +
                "current_semester AS currentSemester, min_attendance AS minAttendance, periods_per_day AS periodsPerDay " +
                "FROM college WHERE id=1");
        HttpUtil.json(ex, 200, Json.obj().put("ok", true).raw("user", userJson(u)).raw("profile", extra)
                .raw("college", college).put("pendingApprovals", pending).toString());
    }

    private static void logout(HttpExchange ex, Connection c) throws IOException, SQLException {
        String token = Auth.token(ex);
        if (token != null) exec(c, "DELETE FROM auth_sessions WHERE token=?", token);
        Auth.setCookie(ex, "", 0);
        ok(ex);
    }

    private static void changePassword(HttpExchange ex, Connection c, Map<String, String> f) throws IOException, SQLException {
        Auth.User u = Auth.require(ex, c);
        String current = required(f, "current", 100);
        String next = required(f, "next", 100);
        Auth.checkPasswordStrength(next);
        String hash = strValue(c, "SELECT password_hash FROM users WHERE id=?", u.id);
        if (!Auth.verify(current, hash)) throw new IllegalArgumentException("Current password is wrong");
        exec(c, "UPDATE users SET password_hash=?, must_change_password=0 WHERE id=?", Auth.hash(next), u.id);
        ok(ex);
    }

    // =====================================================================
    // College & departments
    // =====================================================================

    private static void getCollege(HttpExchange ex, Connection c) throws IOException, SQLException {
        Auth.require(ex, c);
        HttpUtil.json(ex, 200, one(c, "SELECT * FROM college WHERE id=1"));
    }

    private static void saveCollege(HttpExchange ex, Connection c, Map<String, String> f) throws IOException, SQLException {
        Auth.requireAdmin(ex, c);
        Integer min = optInt(f, "min_attendance");
        Integer periods = optInt(f, "periods_per_day");
        if (min != null && (min < 1 || min > 100)) throw new IllegalArgumentException("Minimum attendance must be 1–100");
        if (periods != null && (periods < 1 || periods > 12)) throw new IllegalArgumentException("Periods per day must be 1–12");
        exec(c, "UPDATE college SET name=?, short_name=?, code=?, university=?, address=?, city=?, phone=?, email=?, website=?," +
                " academic_year=?, current_semester=?, min_attendance=COALESCE(?, min_attendance)," +
                " periods_per_day=COALESCE(?, periods_per_day) WHERE id=1",
                required(f, "name", 200), optional(f, "short_name", 50), optional(f, "code", 50), optional(f, "university", 200),
                optional(f, "address", 300), optional(f, "city", 100), optional(f, "phone", 30), optional(f, "email", 150),
                optional(f, "website", 150), optional(f, "academic_year", 20), optional(f, "current_semester", 20), min, periods);
        ok(ex);
    }

    private static void listDepartments(HttpExchange ex, Connection c) throws IOException, SQLException {
        Auth.require(ex, c);
        HttpUtil.json(ex, 200, rows(c,
                "SELECT d.id, d.code, d.name, d.hod_faculty_id AS hodId, h.name AS hodName," +
                " (SELECT COUNT(*) FROM students s WHERE s.dept_id=d.id) AS students," +
                " (SELECT COUNT(*) FROM faculty x WHERE x.dept_id=d.id) AS faculty," +
                " (SELECT COUNT(*) FROM subjects x WHERE x.dept_id=d.id) AS subjects" +
                " FROM departments d LEFT JOIN faculty h ON h.id=d.hod_faculty_id ORDER BY d.code"));
    }

    private static void saveDepartment(HttpExchange ex, Connection c, Map<String, String> f) throws IOException, SQLException {
        Auth.requireAdmin(ex, c);
        Integer id = optInt(f, "id");
        String code = required(f, "code", 20).toUpperCase(Locale.ROOT);
        String name = required(f, "name", 150);
        Integer hod = optInt(f, "hodId");
        Integer clash = intValue(c, "SELECT id FROM departments WHERE code=?", code);
        if (clash != null && !clash.equals(id)) throw new IllegalArgumentException("Department code " + code + " already exists");
        if (id == null) id = insert(c, "INSERT INTO departments (code, name, hod_faculty_id) VALUES (?,?,?)", code, name, hod);
        else exec(c, "UPDATE departments SET code=?, name=?, hod_faculty_id=? WHERE id=?", code, name, hod, id);
        HttpUtil.json(ex, 200, "{\"ok\":true,\"id\":" + id + "}");
    }

    private static void deleteDepartment(HttpExchange ex, Connection c, Map<String, String> f) throws IOException, SQLException {
        Auth.requireAdmin(ex, c);
        int id = reqInt(f, "id");
        int used = intValue(c, "SELECT (SELECT COUNT(*) FROM students WHERE dept_id=?) + (SELECT COUNT(*) FROM subjects WHERE dept_id=?)", id, id);
        if (used > 0) throw new IllegalArgumentException("This department still has students or subjects. Move or remove them first");
        exec(c, "UPDATE faculty SET dept_id=NULL WHERE dept_id=?", id);
        exec(c, "DELETE FROM departments WHERE id=?", id);
        ok(ex);
    }

    // =====================================================================
    // Faculty & user accounts
    // =====================================================================

    private static void listFaculty(HttpExchange ex, Connection c) throws IOException, SQLException {
        Auth.requireStaff(ex, c);
        HttpUtil.json(ex, 200, rows(c,
                "SELECT f.id, f.emp_id AS empId, f.name, f.designation, f.email, f.phone, f.qualification," +
                " f.joined_on AS joinedOn, f.dept_id AS deptId, d.code AS deptCode," +
                " u.id AS userId, u.status AS accountStatus, u.role," +
                " (SELECT COUNT(*) FROM subjects s WHERE s.faculty_id=f.id) AS subjects" +
                " FROM faculty f LEFT JOIN departments d ON d.id=f.dept_id LEFT JOIN users u ON u.faculty_id=f.id" +
                " ORDER BY f.name"));
    }

    /** Admin adds or edits a faculty member. A login is created when an email and password are given. */
    private static void saveFaculty(HttpExchange ex, Connection c, Map<String, String> f) throws IOException, SQLException {
        Auth.requireAdmin(ex, c);
        Integer id = optInt(f, "id");
        String empId = required(f, "empId", 50);
        String name = required(f, "name", 100);
        String email = optional(f, "email", 150);
        if (email != null) email = email.toLowerCase(Locale.ROOT);
        String password = optional(f, "password", 100);

        Integer clash = intValue(c, "SELECT id FROM faculty WHERE emp_id=?", empId);
        if (clash != null && !clash.equals(id)) throw new IllegalArgumentException("Employee ID " + empId + " already exists");

        Object[] vals = { empId, name, optInt(f, "deptId"), optional(f, "designation", 100), email,
                optional(f, "phone", 30), optional(f, "qualification", 150), optional(f, "joinedOn", 10) };
        if (id == null) {
            id = insert(c, "INSERT INTO faculty (emp_id, name, dept_id, designation, email, phone, qualification, joined_on)" +
                    " VALUES (?,?,?,?,?,?,?,?)", vals);
        } else {
            Object[] upd = Arrays.copyOf(vals, vals.length + 1);
            upd[vals.length] = id;
            exec(c, "UPDATE faculty SET emp_id=?, name=?, dept_id=?, designation=?, email=?, phone=?, qualification=?, joined_on=?" +
                    " WHERE id=?", upd);
            exec(c, "UPDATE users SET name=? WHERE faculty_id=?", name, id);
        }

        Integer userId = intValue(c, "SELECT id FROM users WHERE faculty_id=?", id);
        if (userId == null && email != null && password != null) {
            Auth.checkPasswordStrength(password);
            if (intValue(c, "SELECT COUNT(*) FROM users WHERE LOWER(username)=?", email) > 0)
                throw new IllegalArgumentException("Faculty saved, but a login with this email already exists");
            insert(c, "INSERT INTO users (username, password_hash, role, status, name, email, faculty_id, must_change_password)" +
                    " VALUES (?,?,?,?,?,?,?,1)", email, Auth.hash(password), "faculty", "active", name, email, id);
        }
        HttpUtil.json(ex, 200, "{\"ok\":true,\"id\":" + id + "}");
    }

    private static void deleteFaculty(HttpExchange ex, Connection c, Map<String, String> f) throws IOException, SQLException {
        Auth.User me = Auth.requireAdmin(ex, c);
        int id = reqInt(f, "id");
        if (me.facultyId != null && me.facultyId == id) throw new IllegalArgumentException("You cannot remove your own profile");
        exec(c, "UPDATE subjects SET faculty_id=NULL WHERE faculty_id=?", id);
        exec(c, "UPDATE departments SET hod_faculty_id=NULL WHERE hod_faculty_id=?", id);
        exec(c, "DELETE FROM auth_sessions WHERE user_id IN (SELECT id FROM users WHERE faculty_id=?)", id);
        exec(c, "DELETE FROM users WHERE faculty_id=?", id);
        exec(c, "DELETE FROM faculty WHERE id=?", id);
        ok(ex);
    }

    private static void listUsers(HttpExchange ex, Connection c, Map<String, String> q) throws IOException, SQLException {
        Auth.requireAdmin(ex, c);
        String status = q.get("status");
        String sql = "SELECT u.id, u.username, u.role, u.status, u.name, u.email, u.last_login AS lastLogin, u.created_at AS createdAt," +
                " f.emp_id AS empId, f.designation, f.phone, d.code AS deptCode" +
                " FROM users u LEFT JOIN faculty f ON f.id=u.faculty_id LEFT JOIN departments d ON d.id=f.dept_id" +
                " WHERE u.role <> 'student'" + (status != null && !status.isEmpty() ? " AND u.status=?" : "") +
                " ORDER BY u.created_at DESC";
        HttpUtil.json(ex, 200, status != null && !status.isEmpty() ? rows(c, sql, status) : rows(c, sql));
    }

    private static void setUserStatus(HttpExchange ex, Connection c, Map<String, String> f, String status)
            throws IOException, SQLException {
        Auth.User me = Auth.requireAdmin(ex, c);
        int id = reqInt(f, "id");
        if (id == me.id) throw new IllegalArgumentException("You cannot change your own account status");
        exec(c, "UPDATE users SET status=? WHERE id=?", status, id);
        if (!"active".equals(status)) exec(c, "DELETE FROM auth_sessions WHERE user_id=?", id);
        ok(ex);
    }

    private static void rejectUser(HttpExchange ex, Connection c, Map<String, String> f) throws IOException, SQLException {
        Auth.requireAdmin(ex, c);
        int id = reqInt(f, "id");
        Integer facultyId = intValue(c, "SELECT faculty_id FROM users WHERE id=? AND status='pending'", id);
        exec(c, "DELETE FROM users WHERE id=? AND status='pending'", id);
        if (facultyId != null && intValue(c, "SELECT COUNT(*) FROM subjects WHERE faculty_id=?", facultyId) == 0)
            exec(c, "DELETE FROM faculty WHERE id=?", facultyId);
        ok(ex);
    }

    private static void setUserRole(HttpExchange ex, Connection c, Map<String, String> f) throws IOException, SQLException {
        Auth.User me = Auth.requireAdmin(ex, c);
        int id = reqInt(f, "id");
        String role = "admin".equals(f.get("role")) ? "admin" : "faculty";
        if (id == me.id) throw new IllegalArgumentException("You cannot change your own role");
        exec(c, "UPDATE users SET role=? WHERE id=? AND role <> 'student'", role, id);
        ok(ex);
    }

    private static void resetPassword(HttpExchange ex, Connection c, Map<String, String> f) throws IOException, SQLException {
        Auth.requireAdmin(ex, c);
        int id = reqInt(f, "id");
        String password = required(f, "password", 100);
        Auth.checkPasswordStrength(password);
        exec(c, "UPDATE users SET password_hash=?, must_change_password=1 WHERE id=?", Auth.hash(password), id);
        exec(c, "DELETE FROM auth_sessions WHERE user_id=?", id);
        ok(ex);
    }

    // =====================================================================
    // Students
    // =====================================================================

    private static void listStudents(HttpExchange ex, Connection c, Map<String, String> q) throws IOException, SQLException {
        Auth.requireStaff(ex, c);
        StringBuilder sql = new StringBuilder(
                "SELECT s.id, s.name, s.reg_no AS reg, s.dept_id AS deptId, d.code AS deptCode, s.year, s.section, s.batch," +
                " s.email, s.phone, s.parent_phone AS parentPhone, s.gender, s.created_at AS created," +
                " (SELECT COUNT(*) FROM face_descriptors fd WHERE fd.student_id=s.id) AS samples," +
                " (SELECT u.id FROM users u WHERE u.student_id=s.id LIMIT 1) AS userId" +
                " FROM students s LEFT JOIN departments d ON d.id=s.dept_id WHERE 1=1");
        List<Object> params = new ArrayList<>();
        if (optInt(q, "deptId") != null) { sql.append(" AND s.dept_id=?"); params.add(optInt(q, "deptId")); }
        if (optInt(q, "year") != null) { sql.append(" AND s.year=?"); params.add(optInt(q, "year")); }
        if (optional(q, "section", 10) != null) { sql.append(" AND s.section=?"); params.add(optional(q, "section", 10)); }
        if (optional(q, "q", 100) != null) {
            sql.append(" AND (s.name LIKE ? OR s.reg_no LIKE ?)");
            String like = "%" + optional(q, "q", 100) + "%";
            params.add(like); params.add(like);
        }
        sql.append(" ORDER BY d.code, s.year, s.section, s.reg_no");
        HttpUtil.json(ex, 200, rows(c, sql.toString(), params.toArray()));
    }

    /** Enrolled faces for the in-browser matcher; limited to the class roster when a session is given. */
    private static void descriptors(HttpExchange ex, Connection c, Map<String, String> q) throws IOException, SQLException {
        Auth.requireStaff(ex, c);
        Integer sessionId = optInt(q, "sessionId");
        String sql = "SELECT s.reg_no, s.name, d.descriptor FROM students s JOIN face_descriptors d ON d.student_id=s.id";
        List<Object> params = new ArrayList<>();
        if (sessionId != null) {
            sql += " JOIN class_sessions cs ON cs.id=? JOIN subjects sub ON sub.id=cs.subject_id" +
                   " WHERE s.dept_id=sub.dept_id AND s.year=sub.year AND (sub.section IS NULL OR s.section=sub.section)";
            params.add(sessionId);
        }
        sql += " ORDER BY s.reg_no, d.id";
        Map<String, String> names = new LinkedHashMap<>();
        Map<String, List<String>> desc = new LinkedHashMap<>();
        try (PreparedStatement p = c.prepareStatement(sql)) {
            bind(p, params.toArray());
            try (ResultSet rs = p.executeQuery()) {
                while (rs.next()) {
                    String reg = rs.getString("reg_no");
                    names.put(reg, rs.getString("name"));
                    desc.computeIfAbsent(reg, k -> new ArrayList<>()).add(rs.getString("descriptor"));
                }
            }
        }
        StringBuilder b = new StringBuilder("[");
        boolean first = true;
        for (String reg : names.keySet()) {
            if (!first) b.append(',');
            first = false;
            b.append("{\"reg\":").append(HttpUtil.q(reg)).append(",\"name\":").append(HttpUtil.q(names.get(reg)))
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

    /**
     * Enrol a new student or update an existing one (matched by register number), optionally adding face samples.
     * New students get a portal login: username = register number, password = register number (must be changed).
     */
    private static void saveStudent(HttpExchange ex, Connection c, Map<String, String> f) throws IOException, SQLException {
        Auth.requireStaff(ex, c);
        String name = required(f, "name", 100);
        String reg = required(f, "reg", 50).toUpperCase(Locale.ROOT);
        Integer deptId = optInt(f, "deptId");
        Integer year = optInt(f, "year");
        if (year != null && (year < 1 || year > 5)) throw new IllegalArgumentException("Year must be between 1 and 5");
        String section = optional(f, "section", 10);
        if (section != null) section = section.toUpperCase(Locale.ROOT);
        List<String> samples = parseDescriptors(f.get("descriptors"));
        String deptCode = deptId == null ? null : strValue(c, "SELECT code FROM departments WHERE id=?", deptId);

        c.setAutoCommit(false);
        try {
            Integer id = intValue(c, "SELECT id FROM students WHERE reg_no=?", reg);
            Object[] vals = { name, deptCode, deptId, year, section, optional(f, "batch", 20), optional(f, "email", 150),
                    optional(f, "phone", 30), optional(f, "parentPhone", 30), optional(f, "gender", 10) };
            boolean created = id == null;
            if (created) {
                Object[] ins = new Object[vals.length + 1];
                ins[0] = reg;
                System.arraycopy(vals, 0, ins, 1, vals.length);
                id = insert(c, "INSERT INTO students (reg_no, name, department, dept_id, year, section, batch, email, phone," +
                        " parent_phone, gender) VALUES (?,?,?,?,?,?,?,?,?,?,?)", ins);
            } else {
                Object[] upd = Arrays.copyOf(vals, vals.length + 1);
                upd[vals.length] = id;
                exec(c, "UPDATE students SET name=?, department=?, dept_id=?, year=?, section=?, batch=?, email=?, phone=?," +
                        " parent_phone=?, gender=? WHERE id=?", upd);
                exec(c, "UPDATE users SET name=? WHERE student_id=?", name, id);
            }
            if (!samples.isEmpty()) {
                try (PreparedStatement p = c.prepareStatement("INSERT INTO face_descriptors (student_id, descriptor) VALUES (?,?)")) {
                    for (String d : samples) { p.setInt(1, id); p.setString(2, d); p.addBatch(); }
                    p.executeBatch();
                }
                exec(c, "DELETE FROM face_descriptors WHERE student_id=? AND id NOT IN (SELECT id FROM (SELECT id FROM face_descriptors" +
                        " WHERE student_id=? ORDER BY id DESC LIMIT " + MAX_SAMPLES_PER_STUDENT + ") keep_rows)", id, id);
            }
            if (intValue(c, "SELECT COUNT(*) FROM users WHERE student_id=?", id) == 0
                    && intValue(c, "SELECT COUNT(*) FROM users WHERE LOWER(username)=?", reg.toLowerCase(Locale.ROOT)) == 0) {
                insert(c, "INSERT INTO users (username, password_hash, role, status, name, email, student_id, must_change_password)" +
                        " VALUES (?,?,?,?,?,?,?,1)", reg, Auth.hash(reg), "student", "active", name, optional(f, "email", 150), id);
            }
            c.commit();
            HttpUtil.json(ex, 200, Json.obj().put("ok", true).put("id", id).put("created", created)
                    .put("added", samples.size()).toString());
        } catch (SQLException e) {
            c.rollback();
            throw e;
        } finally {
            c.setAutoCommit(true);
        }
    }

    private static void deleteStudent(HttpExchange ex, Connection c, Map<String, String> f) throws IOException, SQLException {
        Auth.requireAdmin(ex, c);
        String reg = required(f, "reg", 50);
        Integer id = intValue(c, "SELECT id FROM students WHERE reg_no=?", reg);
        if (id == null) throw new IllegalArgumentException("No student with register number " + reg);
        exec(c, "DELETE FROM face_descriptors WHERE student_id=?", id);
        exec(c, "DELETE FROM auth_sessions WHERE user_id IN (SELECT id FROM users WHERE student_id=?)", id);
        exec(c, "DELETE FROM users WHERE student_id=?", id);
        exec(c, "DELETE FROM students WHERE id=?", id);
        ok(ex);
    }

    private static void clearFaces(HttpExchange ex, Connection c, Map<String, String> f) throws IOException, SQLException {
        Auth.requireStaff(ex, c);
        int id = reqInt(f, "id");
        HttpUtil.json(ex, 200, "{\"ok\":true,\"deleted\":" + exec(c, "DELETE FROM face_descriptors WHERE student_id=?", id) + "}");
    }

    // =====================================================================
    // Subjects
    // =====================================================================

    private static void listSubjects(HttpExchange ex, Connection c, Map<String, String> q) throws IOException, SQLException {
        Auth.User u = Auth.requireStaff(ex, c);
        boolean mine = u.isFaculty() || "1".equals(q.get("mine"));
        String sql = "SELECT sub.id, sub.code, sub.name, sub.dept_id AS deptId, d.code AS deptCode, sub.year, sub.section," +
                " sub.semester, sub.credits, sub.type, sub.faculty_id AS facultyId, f.name AS facultyName," +
                " (SELECT COUNT(*) FROM students s WHERE s.dept_id=sub.dept_id AND s.year=sub.year" +
                "   AND (sub.section IS NULL OR s.section=sub.section)) AS strength," +
                " (SELECT COUNT(*) FROM class_sessions cs WHERE cs.subject_id=sub.id AND cs.status='closed') AS classesTaken" +
                " FROM subjects sub LEFT JOIN departments d ON d.id=sub.dept_id LEFT JOIN faculty f ON f.id=sub.faculty_id" +
                (mine ? " WHERE sub.faculty_id=?" : "") + " ORDER BY d.code, sub.year, sub.section, sub.code";
        HttpUtil.json(ex, 200, mine ? rows(c, sql, u.facultyId == null ? -1 : u.facultyId) : rows(c, sql));
    }

    private static void saveSubject(HttpExchange ex, Connection c, Map<String, String> f) throws IOException, SQLException {
        Auth.requireAdmin(ex, c);
        Integer id = optInt(f, "id");
        String code = required(f, "code", 30).toUpperCase(Locale.ROOT);
        int deptId = reqInt(f, "deptId");
        int year = reqInt(f, "year");
        String section = optional(f, "section", 10);
        if (section != null) section = section.toUpperCase(Locale.ROOT);
        Object[] vals = { code, required(f, "name", 150), deptId, year, section, optional(f, "semester", 20),
                optInt(f, "facultyId"), optInt(f, "credits"), "Lab".equalsIgnoreCase(f.get("type")) ? "Lab" : "Theory" };
        if (id == null) {
            id = insert(c, "INSERT INTO subjects (code, name, dept_id, year, section, semester, faculty_id, credits, type)" +
                    " VALUES (?,?,?,?,?,?,?,?,?)", vals);
        } else {
            Object[] upd = Arrays.copyOf(vals, vals.length + 1);
            upd[vals.length] = id;
            exec(c, "UPDATE subjects SET code=?, name=?, dept_id=?, year=?, section=?, semester=?, faculty_id=?, credits=?, type=?" +
                    " WHERE id=?", upd);
        }
        HttpUtil.json(ex, 200, "{\"ok\":true,\"id\":" + id + "}");
    }

    private static void deleteSubject(HttpExchange ex, Connection c, Map<String, String> f) throws IOException, SQLException {
        Auth.requireAdmin(ex, c);
        int id = reqInt(f, "id");
        if (intValue(c, "SELECT COUNT(*) FROM class_sessions WHERE subject_id=?", id) > 0)
            throw new IllegalArgumentException("Attendance has already been taken for this subject, so it can't be deleted");
        exec(c, "DELETE FROM subjects WHERE id=?", id);
        ok(ex);
    }

    // =====================================================================
    // Class sessions (one period of one subject) & attendance
    // =====================================================================

    /** Subject row for a session, checking the user may take attendance for it. */
    private static int[] sessionAccess(Connection c, Auth.User u, int sessionId) throws SQLException {
        try (PreparedStatement p = c.prepareStatement(
                "SELECT cs.subject_id, sub.faculty_id, cs.status FROM class_sessions cs JOIN subjects sub ON sub.id=cs.subject_id" +
                " WHERE cs.id=?")) {
            p.setInt(1, sessionId);
            try (ResultSet rs = p.executeQuery()) {
                if (!rs.next()) throw new IllegalArgumentException("Class session not found");
                int subjectId = rs.getInt(1);
                int facultyId = rs.getInt(2);
                boolean noFaculty = rs.wasNull();
                if (!u.isAdmin() && (noFaculty || u.facultyId == null || facultyId != u.facultyId))
                    throw new Auth.Denied(403, "This class belongs to another faculty member");
                return new int[]{ subjectId, "open".equals(rs.getString(3)) ? 1 : 0 };
            }
        }
    }

    private static void startSession(HttpExchange ex, Connection c, Map<String, String> f) throws IOException, SQLException {
        Auth.User u = Auth.requireStaff(ex, c);
        int subjectId = reqInt(f, "subjectId");
        int period = reqInt(f, "period");
        if (period < 1 || period > 12) throw new IllegalArgumentException("Period must be between 1 and 12");
        Integer owner = intValue(c, "SELECT faculty_id FROM subjects WHERE id=?", subjectId);
        if (intValue(c, "SELECT COUNT(*) FROM subjects WHERE id=?", subjectId) == 0)
            throw new IllegalArgumentException("Subject not found");
        if (!u.isAdmin() && (owner == null || !owner.equals(u.facultyId)))
            throw new Auth.Denied(403, "You are not assigned to this subject");

        Integer existing = intValue(c, "SELECT id FROM class_sessions WHERE subject_id=? AND session_date=CURDATE() AND period=?",
                subjectId, period);
        if (existing == null) {
            existing = insert(c, "INSERT INTO class_sessions (subject_id, faculty_id, session_date, period, topic, status)" +
                    " VALUES (?,?,CURDATE(),?,?,'open')", subjectId, u.facultyId, period, optional(f, "topic", 200));
        } else {
            exec(c, "UPDATE class_sessions SET status='open', closed_at=NULL, topic=COALESCE(?, topic) WHERE id=?",
                    optional(f, "topic", 200), existing);
        }
        HttpUtil.json(ex, 200, Json.obj().put("ok", true).raw("session", sessionJson(c, existing)).toString());
    }

    private static String sessionJson(Connection c, int id) throws SQLException {
        return one(c, "SELECT cs.id, cs.subject_id AS subjectId, sub.code AS subjectCode, sub.name AS subjectName," +
                " d.code AS deptCode, sub.year, sub.section, cs.session_date AS date, cs.period, cs.topic, cs.status," +
                " cs.started_at AS startedAt, cs.closed_at AS closedAt, f.name AS facultyName" +
                " FROM class_sessions cs JOIN subjects sub ON sub.id=cs.subject_id LEFT JOIN departments d ON d.id=sub.dept_id" +
                " LEFT JOIN faculty f ON f.id=cs.faculty_id WHERE cs.id=?", id);
    }

    private static void listSessions(HttpExchange ex, Connection c, Map<String, String> q) throws IOException, SQLException {
        Auth.User u = Auth.requireStaff(ex, c);
        StringBuilder sql = new StringBuilder(
                "SELECT cs.id, cs.subject_id AS subjectId, sub.code AS subjectCode, sub.name AS subjectName, d.code AS deptCode," +
                " sub.year, sub.section, cs.session_date AS date, cs.period, cs.topic, cs.status, f.name AS facultyName," +
                " (SELECT COUNT(*) FROM attendance a WHERE a.session_id=cs.id AND a.status='Present') AS present," +
                " (SELECT COUNT(*) FROM attendance a WHERE a.session_id=cs.id AND a.status='Absent') AS absent," +
                " (SELECT COUNT(*) FROM students s WHERE s.dept_id=sub.dept_id AND s.year=sub.year" +
                "   AND (sub.section IS NULL OR s.section=sub.section)) AS strength" +
                " FROM class_sessions cs JOIN subjects sub ON sub.id=cs.subject_id LEFT JOIN departments d ON d.id=sub.dept_id" +
                " LEFT JOIN faculty f ON f.id=cs.faculty_id WHERE 1=1");
        List<Object> params = new ArrayList<>();
        if (u.isFaculty() || "1".equals(q.get("mine"))) { sql.append(" AND sub.faculty_id=?"); params.add(u.facultyId == null ? -1 : u.facultyId); }
        if (dateParam(q, "date") != null) { sql.append(" AND cs.session_date=?"); params.add(dateParam(q, "date")); }
        if (optInt(q, "subjectId") != null) { sql.append(" AND cs.subject_id=?"); params.add(optInt(q, "subjectId")); }
        if ("open".equals(q.get("status"))) sql.append(" AND cs.status='open'");
        sql.append(" ORDER BY cs.session_date DESC, cs.period DESC, cs.id DESC LIMIT 300");
        HttpUtil.json(ex, 200, rows(c, sql.toString(), params.toArray()));
    }

    /** The class list for a session with each student's mark (or none yet). */
    private static void roster(HttpExchange ex, Connection c, Map<String, String> q) throws IOException, SQLException {
        Auth.User u = Auth.requireStaff(ex, c);
        int id = reqInt(q, "id");
        sessionAccess(c, u, id);
        String list = rows(c,
                "SELECT s.id, s.reg_no AS reg, s.name, s.section," +
                " (SELECT COUNT(*) FROM face_descriptors fd WHERE fd.student_id=s.id) AS samples," +
                " a.status, a.method, a.confidence, a.time_stamp AS time" +
                " FROM class_sessions cs JOIN subjects sub ON sub.id=cs.subject_id" +
                " JOIN students s ON s.dept_id=sub.dept_id AND s.year=sub.year AND (sub.section IS NULL OR s.section=sub.section)" +
                " LEFT JOIN attendance a ON a.session_id=cs.id AND a.student_id=s.reg_no" +
                " WHERE cs.id=? ORDER BY s.reg_no", id);
        HttpUtil.json(ex, 200, Json.obj().put("ok", true).raw("session", sessionJson(c, id)).raw("students", list).toString());
    }

    /** Close the period: everyone on the roster who wasn't marked is recorded Absent. */
    private static void closeSession(HttpExchange ex, Connection c, Map<String, String> f) throws IOException, SQLException {
        Auth.User u = Auth.requireStaff(ex, c);
        int id = reqInt(f, "id");
        int subjectId = sessionAccess(c, u, id)[0];
        int absent = exec(c,
                "INSERT INTO attendance (student_name, student_id, status, method, session_id, subject_id, marked_by)" +
                " SELECT s.name, s.reg_no, 'Absent', 'auto-close', cs.id, cs.subject_id, ?" +
                " FROM class_sessions cs JOIN subjects sub ON sub.id=cs.subject_id" +
                " JOIN students s ON s.dept_id=sub.dept_id AND s.year=sub.year AND (sub.section IS NULL OR s.section=sub.section)" +
                " WHERE cs.id=? AND NOT EXISTS (SELECT 1 FROM attendance a WHERE a.session_id=cs.id AND a.student_id=s.reg_no)",
                u.id, id);
        exec(c, "UPDATE class_sessions SET status='closed', closed_at=NOW() WHERE id=?", id);
        int present = intValue(c, "SELECT COUNT(*) FROM attendance WHERE session_id=? AND status='Present'", id);
        HttpUtil.json(ex, 200, Json.obj().put("ok", true).put("present", present).put("markedAbsent", absent)
                .put("subjectId", subjectId).toString());
    }

    private static void reopenSession(HttpExchange ex, Connection c, Map<String, String> f) throws IOException, SQLException {
        Auth.User u = Auth.requireStaff(ex, c);
        int id = reqInt(f, "id");
        sessionAccess(c, u, id);
        exec(c, "DELETE FROM attendance WHERE session_id=? AND method='auto-close'", id);
        exec(c, "UPDATE class_sessions SET status='open', closed_at=NULL WHERE id=?", id);
        ok(ex);
    }

    private static void deleteSession(HttpExchange ex, Connection c, Map<String, String> f) throws IOException, SQLException {
        Auth.User u = Auth.requireStaff(ex, c);
        int id = reqInt(f, "id");
        sessionAccess(c, u, id);
        exec(c, "DELETE FROM attendance WHERE session_id=?", id);
        exec(c, "DELETE FROM class_sessions WHERE id=?", id);
        ok(ex);
    }

    /**
     * Mark one student in a session.
     * method=auto (face recognition) never overrides an existing mark; manual marks create or change it.
     */
    private static void mark(HttpExchange ex, Connection c, Map<String, String> f) throws IOException, SQLException {
        Auth.User u = Auth.requireStaff(ex, c);
        int sessionId = reqInt(f, "sessionId");
        int[] access = sessionAccess(c, u, sessionId);
        if (access[1] == 0) throw new IllegalArgumentException("This class is closed. Reopen it to change attendance");
        String reg = required(f, "reg", 50);
        String method = "auto".equalsIgnoreCase(f.get("method")) ? "auto" : "manual";
        String status = "Absent".equalsIgnoreCase(f.get("status")) ? "Absent"
                : "OD".equalsIgnoreCase(f.get("status")) ? "OD" : "Present";
        Double confidence = null;
        if (f.get("confidence") != null && !f.get("confidence").isEmpty()) {
            try {
                double v = Double.parseDouble(f.get("confidence"));
                if (v >= 0 && v <= 1) confidence = v;
            } catch (NumberFormatException ignored) {}
        }

        String name = strValue(c,
                "SELECT s.name FROM class_sessions cs JOIN subjects sub ON sub.id=cs.subject_id" +
                " JOIN students s ON s.dept_id=sub.dept_id AND s.year=sub.year AND (sub.section IS NULL OR s.section=sub.section)" +
                " WHERE cs.id=? AND s.reg_no=?", sessionId, reg);
        if (name == null) throw new IllegalArgumentException(reg + " is not in this class");

        Integer rowId = intValue(c, "SELECT id FROM attendance WHERE session_id=? AND student_id=? ORDER BY id LIMIT 1", sessionId, reg);
        String old = rowId == null ? null : strValue(c, "SELECT status FROM attendance WHERE id=?", rowId);
        String result;
        if (rowId != null && "auto".equals(method)) {
            result = "already";
        } else if (rowId != null) {
            exec(c, "UPDATE attendance SET status=?, method='manual', marked_by=?, time_stamp=NOW() WHERE id=?", status, u.id, rowId);
            result = status.equals(old) ? "already" : "updated";
        } else {
            insert(c, "INSERT INTO attendance (student_name, student_id, status, method, confidence, session_id, subject_id, marked_by)" +
                    " VALUES (?,?,?,?,?,?,?,?)", name, reg, status, method, confidence, sessionId, access[0], u.id);
            result = "marked";
        }
        HttpUtil.json(ex, 200, Json.obj().put("ok", true).put("result", result).put("name", name).put("reg", reg)
                .put("status", status).toString());
    }

    // =====================================================================
    // Dashboard & reports
    // =====================================================================

    // Attendance % only counts closed periods, so absentees are already recorded. OD (on duty) counts as present.
    private static final String PCT_ROWS =
            " FROM attendance a JOIN class_sessions cs ON cs.id=a.session_id AND cs.status='closed'";

    private static void dashboard(HttpExchange ex, Connection c) throws IOException, SQLException {
        Auth.User u = Auth.requireStaff(ex, c);
        int min = minAttendance(c);
        Json.Obj o = Json.obj().put("ok", true).put("minAttendance", min);
        if (u.isAdmin()) {
            o.put("students", intValue(c, "SELECT COUNT(*) FROM students"))
             .put("faculty", intValue(c, "SELECT COUNT(*) FROM faculty"))
             .put("departments", intValue(c, "SELECT COUNT(*) FROM departments"))
             .put("subjects", intValue(c, "SELECT COUNT(*) FROM subjects"))
             .put("pendingApprovals", intValue(c, "SELECT COUNT(*) FROM users WHERE status='pending'"))
             .put("enrolledFaces", intValue(c, "SELECT COUNT(DISTINCT student_id) FROM face_descriptors"));
        } else {
            int fid = u.facultyId == null ? -1 : u.facultyId;
            o.put("subjects", intValue(c, "SELECT COUNT(*) FROM subjects WHERE faculty_id=?", fid))
             .put("students", intValue(c, "SELECT COUNT(*) FROM students s WHERE EXISTS (SELECT 1 FROM subjects sub" +
                     " WHERE sub.faculty_id=? AND s.dept_id=sub.dept_id AND s.year=sub.year" +
                     " AND (sub.section IS NULL OR s.section=sub.section))", fid));
        }
        String scope = u.isAdmin() ? "" : " AND sub.faculty_id=" + (u.facultyId == null ? -1 : u.facultyId);
        o.put("classesToday", intValue(c, "SELECT COUNT(*) FROM class_sessions cs JOIN subjects sub ON sub.id=cs.subject_id" +
                " WHERE cs.session_date=CURDATE()" + scope))
         .put("presentToday", intValue(c, "SELECT COUNT(*) FROM attendance a JOIN class_sessions cs ON cs.id=a.session_id" +
                " JOIN subjects sub ON sub.id=cs.subject_id WHERE cs.session_date=CURDATE() AND a.status IN ('Present','OD')" + scope))
         .put("aiMarkedToday", intValue(c, "SELECT COUNT(*) FROM attendance a JOIN class_sessions cs ON cs.id=a.session_id" +
                " JOIN subjects sub ON sub.id=cs.subject_id WHERE cs.session_date=CURDATE() AND a.method='auto'" + scope));
        Integer overall = intValue(c, "SELECT ROUND(100 * SUM(a.status IN ('Present','OD')) / COUNT(*))" + PCT_ROWS +
                " JOIN subjects sub ON sub.id=cs.subject_id WHERE 1=1" + scope);
        o.put("overallPercent", overall);

        o.raw("todaySessions", rows(c,
                "SELECT cs.id, sub.code AS subjectCode, sub.name AS subjectName, d.code AS deptCode, sub.year, sub.section," +
                " cs.period, cs.status, f.name AS facultyName," +
                " (SELECT COUNT(*) FROM attendance a WHERE a.session_id=cs.id AND a.status IN ('Present','OD')) AS present," +
                " (SELECT COUNT(*) FROM students s WHERE s.dept_id=sub.dept_id AND s.year=sub.year" +
                "   AND (sub.section IS NULL OR s.section=sub.section)) AS strength" +
                " FROM class_sessions cs JOIN subjects sub ON sub.id=cs.subject_id LEFT JOIN departments d ON d.id=sub.dept_id" +
                " LEFT JOIN faculty f ON f.id=cs.faculty_id WHERE cs.session_date=CURDATE()" + scope +
                " ORDER BY cs.period"));

        o.raw("departmentPercent", rows(c,
                "SELECT d.code, ROUND(100 * SUM(a.status IN ('Present','OD')) / COUNT(*)) AS percent, COUNT(*) AS marks" + PCT_ROWS +
                " JOIN subjects sub ON sub.id=cs.subject_id JOIN departments d ON d.id=sub.dept_id WHERE 1=1" + scope +
                " GROUP BY d.code ORDER BY d.code"));

        o.raw("last7Days", rows(c,
                "SELECT cs.session_date AS date, ROUND(100 * SUM(a.status IN ('Present','OD')) / COUNT(*)) AS percent" + PCT_ROWS +
                " JOIN subjects sub ON sub.id=cs.subject_id WHERE cs.session_date >= DATE_SUB(CURDATE(), INTERVAL 6 DAY)" + scope +
                " GROUP BY cs.session_date ORDER BY cs.session_date"));

        o.raw("shortage", rows(c,
                "SELECT x.reg, x.name, x.deptCode, x.year, x.section, x.percent FROM (" +
                " SELECT s.reg_no AS reg, s.name, d.code AS deptCode, s.year, s.section," +
                " ROUND(100 * SUM(a.status IN ('Present','OD')) / COUNT(*)) AS percent" + PCT_ROWS +
                " JOIN subjects sub ON sub.id=cs.subject_id JOIN students s ON s.reg_no=a.student_id" +
                " LEFT JOIN departments d ON d.id=s.dept_id WHERE 1=1" + scope +
                " GROUP BY s.reg_no, s.name, d.code, s.year, s.section) x WHERE x.percent < ? ORDER BY x.percent LIMIT 10", min));
        o.put("shortageCount", intValue(c,
                "SELECT COUNT(*) FROM (SELECT a.student_id, 100 * SUM(a.status IN ('Present','OD')) / COUNT(*) AS pct" + PCT_ROWS +
                " JOIN subjects sub ON sub.id=cs.subject_id WHERE 1=1" + scope + " GROUP BY a.student_id) x WHERE x.pct < ?", min));
        HttpUtil.json(ex, 200, o.toString());
    }

    /** Per-student attendance query (SQL + parameters), optionally for one subject or one class. */
    private static Object[] studentReport(Connection c, Auth.User u, Map<String, String> q) throws SQLException {
        StringBuilder sql = new StringBuilder(
                "SELECT s.reg_no AS reg, s.name, d.code AS deptCode, s.year, s.section," +
                " COUNT(a.id) AS total, COALESCE(SUM(a.status='Present'),0) AS present, COALESCE(SUM(a.status='OD'),0) AS od," +
                " COALESCE(SUM(a.status='Absent'),0) AS absent," +
                " CASE WHEN COUNT(a.id)=0 THEN NULL ELSE ROUND(100 * SUM(a.status IN ('Present','OD')) / COUNT(a.id), 1) END AS percent" +
                " FROM students s LEFT JOIN departments d ON d.id=s.dept_id" +
                " LEFT JOIN (SELECT a.* FROM attendance a JOIN class_sessions cs ON cs.id=a.session_id AND cs.status='closed'" +
                "   JOIN subjects sub ON sub.id=cs.subject_id WHERE 1=1");
        List<Object> params = new ArrayList<>();
        Integer subjectId = optInt(q, "subjectId");
        if (subjectId != null) { sql.append(" AND sub.id=?"); params.add(subjectId); }
        if (u.isFaculty()) { sql.append(" AND sub.faculty_id=?"); params.add(u.facultyId == null ? -1 : u.facultyId); }
        String from = dateParam(q, "from"), to = dateParam(q, "to");
        if (from != null) { sql.append(" AND cs.session_date>=?"); params.add(from); }
        if (to != null) { sql.append(" AND cs.session_date<=?"); params.add(to); }
        sql.append(") a ON a.student_id=s.reg_no WHERE 1=1");
        if (subjectId != null) {
            sql.append(" AND EXISTS (SELECT 1 FROM subjects sub WHERE sub.id=? AND s.dept_id=sub.dept_id AND s.year=sub.year" +
                    " AND (sub.section IS NULL OR s.section=sub.section))");
            params.add(subjectId);
        } else if (u.isFaculty()) {
            sql.append(" AND EXISTS (SELECT 1 FROM subjects sub WHERE sub.faculty_id=? AND s.dept_id=sub.dept_id AND s.year=sub.year" +
                    " AND (sub.section IS NULL OR s.section=sub.section))");
            params.add(u.facultyId == null ? -1 : u.facultyId);
        }
        if (optInt(q, "deptId") != null) { sql.append(" AND s.dept_id=?"); params.add(optInt(q, "deptId")); }
        if (optInt(q, "year") != null) { sql.append(" AND s.year=?"); params.add(optInt(q, "year")); }
        if (optional(q, "section", 10) != null) { sql.append(" AND s.section=?"); params.add(optional(q, "section", 10)); }
        sql.append(" GROUP BY s.reg_no, s.name, d.code, s.year, s.section ORDER BY d.code, s.year, s.section, s.reg_no");
        String all = "SELECT * FROM (" + sql + ") r";
        if ("1".equals(q.get("shortage"))) {
            all += " WHERE r.percent IS NOT NULL AND r.percent < ?";
            params.add(minAttendance(c));
        }
        return new Object[]{ all, params.toArray() };
    }

    private static void reportStudents(HttpExchange ex, Connection c, Map<String, String> q) throws IOException, SQLException {
        Auth.User u = Auth.requireStaff(ex, c);
        HttpUtil.json(ex, 200, Json.obj().put("ok", true).put("minAttendance", minAttendance(c))
                .raw("rows", rowsOf(c, studentReport(c, u, q))).toString());
    }

    private static void reportSubjects(HttpExchange ex, Connection c, Map<String, String> q) throws IOException, SQLException {
        Auth.User u = Auth.requireStaff(ex, c);
        String sql = "SELECT sub.id, sub.code, sub.name, d.code AS deptCode, sub.year, sub.section, f.name AS facultyName," +
                " (SELECT COUNT(*) FROM class_sessions cs WHERE cs.subject_id=sub.id AND cs.status='closed') AS classes," +
                " (SELECT ROUND(100 * SUM(a.status IN ('Present','OD')) / COUNT(*), 1) FROM attendance a" +
                "   JOIN class_sessions cs ON cs.id=a.session_id AND cs.status='closed' WHERE cs.subject_id=sub.id) AS percent" +
                " FROM subjects sub LEFT JOIN departments d ON d.id=sub.dept_id LEFT JOIN faculty f ON f.id=sub.faculty_id" +
                (u.isFaculty() ? " WHERE sub.faculty_id=?" : "") + " ORDER BY d.code, sub.year, sub.section, sub.code";
        HttpUtil.json(ex, 200, u.isFaculty() ? rows(c, sql, u.facultyId == null ? -1 : u.facultyId) : rows(c, sql));
    }

    private static String rowsOf(Connection c, Object[] query) throws SQLException {
        return rows(c, (String) query[0], (Object[]) query[1]);
    }

    private static void exportCsv(HttpExchange ex, Connection c, Map<String, String> q) throws IOException, SQLException {
        Auth.User u = Auth.requireStaff(ex, c);
        Object[] query = studentReport(c, u, q);
        StringBuilder b = new StringBuilder("Register No,Name,Department,Year,Section,Classes,Present,OD,Absent,Attendance %\n");
        try (PreparedStatement p = c.prepareStatement((String) query[0])) {
            bind(p, (Object[]) query[1]);
            try (ResultSet rs = p.executeQuery()) {
                while (rs.next()) {
                    String pct = rs.getString("percent");
                    b.append(HttpUtil.csv(rs.getString("reg"))).append(',').append(HttpUtil.csv(rs.getString("name"))).append(',')
                     .append(HttpUtil.csv(rs.getString("deptCode"))).append(',').append(HttpUtil.csv(rs.getString("year"))).append(',')
                     .append(HttpUtil.csv(rs.getString("section"))).append(',').append(rs.getInt("total")).append(',')
                     .append(rs.getInt("present")).append(',').append(rs.getInt("od")).append(',').append(rs.getInt("absent"))
                     .append(',').append(pct == null ? "" : pct).append('\n');
                }
            }
        }
        ex.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"attendance-report.csv\"");
        HttpUtil.send(ex, 200, "text/csv; charset=utf-8", b.toString().getBytes(StandardCharsets.UTF_8));
    }

    /** A student's own attendance, per subject, plus recent periods. */
    private static void myAttendance(HttpExchange ex, Connection c) throws IOException, SQLException {
        Auth.User u = Auth.require(ex, c);
        if (u.studentId == null) throw new Auth.Denied(403, "This page is for students");
        String reg = strValue(c, "SELECT reg_no FROM students WHERE id=?", u.studentId);
        String subjects = rows(c,
                "SELECT sub.id, sub.code, sub.name, sub.type, f.name AS facultyName," +
                " COUNT(a.id) AS total, COALESCE(SUM(a.status='Present'),0) AS present, COALESCE(SUM(a.status='OD'),0) AS od," +
                " COALESCE(SUM(a.status='Absent'),0) AS absent," +
                " CASE WHEN COUNT(a.id)=0 THEN NULL ELSE ROUND(100 * SUM(a.status IN ('Present','OD')) / COUNT(a.id), 1) END AS percent" +
                " FROM students s JOIN subjects sub ON s.dept_id=sub.dept_id AND s.year=sub.year AND (sub.section IS NULL OR s.section=sub.section)" +
                " LEFT JOIN faculty f ON f.id=sub.faculty_id" +
                " LEFT JOIN (SELECT a.* FROM attendance a JOIN class_sessions cs ON cs.id=a.session_id AND cs.status='closed') a" +
                "   ON a.subject_id=sub.id AND a.student_id=s.reg_no" +
                " WHERE s.id=? GROUP BY sub.id, sub.code, sub.name, sub.type, f.name ORDER BY sub.code", u.studentId);
        String recent = rows(c,
                "SELECT cs.session_date AS date, cs.period, sub.code AS subjectCode, sub.name AS subjectName, a.status, a.method" +
                " FROM attendance a JOIN class_sessions cs ON cs.id=a.session_id JOIN subjects sub ON sub.id=cs.subject_id" +
                " WHERE a.student_id=? ORDER BY cs.session_date DESC, cs.period DESC LIMIT 40", reg);
        Integer overall = intValue(c, "SELECT ROUND(100 * SUM(a.status IN ('Present','OD')) / COUNT(*))" + PCT_ROWS +
                " WHERE a.student_id=?", reg);
        HttpUtil.json(ex, 200, Json.obj().put("ok", true).put("minAttendance", minAttendance(c)).put("overall", overall)
                .raw("subjects", subjects).raw("recent", recent).toString());
    }

    // =====================================================================
    // Headcount snapshots
    // =====================================================================

    private static void saveFaceLog(HttpExchange ex, Connection c, Map<String, String> f) throws IOException, SQLException {
        Auth.requireStaff(ex, c);
        int count = reqInt(f, "count");
        Integer recognized = optInt(f, "recognized");
        if (count < 0 || (recognized != null && recognized < 0)) throw new IllegalArgumentException("counts cannot be negative");
        exec(c, "INSERT INTO face_log (face_count, recognized_count) VALUES (?,?)", count, recognized == null ? 0 : recognized);
        ok(ex);
    }

    private static void listFaceLog(HttpExchange ex, Connection c) throws IOException, SQLException {
        Auth.requireStaff(ex, c);
        HttpUtil.json(ex, 200, rows(c, "SELECT id, face_count AS faces, recognized_count AS recognized, logged_at AS time" +
                " FROM face_log ORDER BY id DESC LIMIT 100"));
    }

    private static void clearFaceLog(HttpExchange ex, Connection c) throws IOException, SQLException {
        Auth.requireAdmin(ex, c);
        HttpUtil.json(ex, 200, "{\"ok\":true,\"deleted\":" + exec(c, "DELETE FROM face_log") + "}");
    }
}
