import com.sun.net.httpserver.HttpExchange;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.*;
import java.util.Base64;

/** Password hashing (PBKDF2), login sessions in an HttpOnly cookie, and role checks. */
public final class Auth {

    public static final String COOKIE = "sv_session";
    private static final int ITERATIONS = 120_000;
    private static final int SESSION_DAYS = 7;
    private static final SecureRandom RANDOM = new SecureRandom();

    private Auth() {}

    /** The signed-in user for a request. */
    public static final class User {
        public final int id;
        public final String username, role, name, email, status;
        public final Integer facultyId, studentId;
        public final boolean mustChangePassword;

        User(ResultSet rs) throws SQLException {
            id = rs.getInt("id");
            username = rs.getString("username");
            role = rs.getString("role");
            name = rs.getString("name");
            email = rs.getString("email");
            status = rs.getString("status");
            int f = rs.getInt("faculty_id");
            facultyId = rs.wasNull() ? null : f;
            int st = rs.getInt("student_id");
            studentId = rs.wasNull() ? null : st;
            mustChangePassword = rs.getBoolean("must_change_password");
        }

        public boolean isAdmin() { return "admin".equals(role); }
        public boolean isFaculty() { return "faculty".equals(role); }
        public boolean isStudent() { return "student".equals(role); }
        public boolean isStaff() { return isAdmin() || isFaculty(); }
    }

    /** Thrown when a request is not signed in (401) or not allowed (403). */
    public static final class Denied extends RuntimeException {
        public final int code;
        Denied(int code, String msg) { super(msg); this.code = code; }
    }

    // ---------- passwords ----------

    public static String hash(String password) {
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        byte[] h = pbkdf2(password, salt, ITERATIONS);
        return "pbkdf2$" + ITERATIONS + "$" + b64(salt) + "$" + b64(h);
    }

    public static boolean verify(String password, String stored) {
        if (password == null || stored == null) return false;
        String[] p = stored.split("\\$");
        if (p.length != 4 || !"pbkdf2".equals(p[0])) return false;
        byte[] salt = Base64.getDecoder().decode(p[2]);
        byte[] expected = Base64.getDecoder().decode(p[3]);
        byte[] actual = pbkdf2(password, salt, Integer.parseInt(p[1]));
        return MessageDigest.isEqual(expected, actual);
    }

    public static void checkPasswordStrength(String password) {
        if (password == null || password.length() < 6)
            throw new IllegalArgumentException("Password must be at least 6 characters");
        if (password.length() > 100) throw new IllegalArgumentException("Password is too long");
    }

    private static byte[] pbkdf2(String password, byte[] salt, int iterations) {
        try {
            PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, iterations, 256);
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (Exception e) {
            throw new IllegalStateException("Password hashing failed", e);
        }
    }

    private static String b64(byte[] b) { return Base64.getEncoder().encodeToString(b); }

    // ---------- sessions ----------

    public static String newSession(Connection c, int userId) throws SQLException {
        byte[] t = new byte[32];
        RANDOM.nextBytes(t);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(t);
        try (PreparedStatement p = c.prepareStatement(
                "INSERT INTO auth_sessions (token, user_id, expires_at) VALUES (?,?, DATE_ADD(NOW(), INTERVAL " + SESSION_DAYS + " DAY))")) {
            p.setString(1, token);
            p.setInt(2, userId);
            p.executeUpdate();
        }
        try (PreparedStatement p = c.prepareStatement("UPDATE users SET last_login=NOW() WHERE id=?")) {
            p.setInt(1, userId);
            p.executeUpdate();
        }
        try (Statement s = c.createStatement()) {
            s.executeUpdate("DELETE FROM auth_sessions WHERE expires_at < NOW()");
        }
        return token;
    }

    public static void setCookie(HttpExchange ex, String token, int maxAgeSeconds) {
        boolean https = "https".equalsIgnoreCase(ex.getRequestHeaders().getFirst("X-Forwarded-Proto"));
        ex.getResponseHeaders().add("Set-Cookie", COOKIE + "=" + token + "; Path=/; HttpOnly; SameSite=Lax; Max-Age="
                + maxAgeSeconds + (https ? "; Secure" : ""));
    }

    public static void setSessionCookie(HttpExchange ex, String token) {
        setCookie(ex, token, SESSION_DAYS * 24 * 3600);
    }

    public static String token(HttpExchange ex) {
        String header = ex.getRequestHeaders().getFirst("Cookie");
        if (header == null) return null;
        for (String part : header.split(";")) {
            String kv = part.trim();
            if (kv.startsWith(COOKIE + "=")) return kv.substring(COOKIE.length() + 1);
        }
        return null;
    }

    /** The signed-in user, or null. */
    public static User current(HttpExchange ex, Connection c) throws SQLException {
        String token = token(ex);
        if (token == null || token.length() > 64) return null;
        try (PreparedStatement p = c.prepareStatement(
                "SELECT u.* FROM auth_sessions s JOIN users u ON u.id = s.user_id " +
                "WHERE s.token=? AND s.expires_at > NOW() AND u.status='active'")) {
            p.setString(1, token);
            try (ResultSet rs = p.executeQuery()) { return rs.next() ? new User(rs) : null; }
        }
    }

    public static User require(HttpExchange ex, Connection c) throws SQLException {
        User u = current(ex, c);
        if (u == null) throw new Denied(401, "Please sign in");
        return u;
    }

    public static User requireStaff(HttpExchange ex, Connection c) throws SQLException {
        User u = require(ex, c);
        if (!u.isStaff()) throw new Denied(403, "Only faculty and admins can do this");
        return u;
    }

    public static User requireAdmin(HttpExchange ex, Connection c) throws SQLException {
        User u = require(ex, c);
        if (!u.isAdmin()) throw new Denied(403, "Only admins can do this");
        return u;
    }

    public static User load(Connection c, int userId) throws SQLException {
        try (PreparedStatement p = c.prepareStatement("SELECT * FROM users WHERE id=?")) {
            p.setInt(1, userId);
            try (ResultSet rs = p.executeQuery()) { return rs.next() ? new User(rs) : null; }
        }
    }
}
