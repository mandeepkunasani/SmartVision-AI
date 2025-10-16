import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.*;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.sql.*;
import java.util.HashMap;
import java.util.Map;

public class SmartVisionServer {

    static final String DB_URL = "jdbc:mysql://localhost:3306/smartvisiondb";
    static final String DB_USER = "root";
    static final String DB_PASS = "root";

    public static void main(String[] args) throws Exception {

        HttpServer server = HttpServer.create(new InetSocketAddress(8080), 0);

        // ✅ Serve Frontend Page
        server.createContext("/", exchange -> {
            try {
                byte[] page = Files.readAllBytes(Paths.get("public/index.html"));
                exchange.getResponseHeaders().add("Content-Type", "text/html");
                exchange.sendResponseHeaders(200, page.length);
                exchange.getResponseBody().write(page);
            } catch (Exception e) {
                String error = "<h1>Error loading UI</h1>";
                exchange.sendResponseHeaders(500, error.length());
                exchange.getResponseBody().write(error.getBytes());
            }
            exchange.close();
        });

        // ✅ Add Attendance
        server.createContext("/add", exchange -> {
            if (exchange.getRequestMethod().equalsIgnoreCase("POST")) {
                BufferedReader reader = new BufferedReader(
                        new InputStreamReader(exchange.getRequestBody(), StandardCharsets.UTF_8));
                String formData = reader.readLine();
                Map<String, String> form = parseForm(formData);

                try {
                    Connection conn = DriverManager.getConnection(DB_URL, DB_USER, DB_PASS);
                    PreparedStatement stmt = conn.prepareStatement(
                            "INSERT INTO attendance (student_name, student_id, status) VALUES (?, ?, ?)");
                    stmt.setString(1, form.get("studentName"));
                    stmt.setString(2, form.get("studentId"));
                    stmt.setString(3, form.get("status"));
                    stmt.executeUpdate();
                    conn.close();
                } catch (Exception e) {
                    e.printStackTrace();
                }

                String resp = "<script>alert('Attendance Saved ✅');window.location='/'</script>";
                exchange.sendResponseHeaders(200, resp.length());
                exchange.getResponseBody().write(resp.getBytes());
                exchange.close();
            }
        });

        // ✅ Show Attendance Table
        server.createContext("/list", new AttendanceAPI());

        // ✅ Today Present Count
        server.createContext("/count", exchange -> {
            String response = "0";
            try {
                Connection conn = DriverManager.getConnection(DB_URL, DB_USER, DB_PASS);
                PreparedStatement stmt = conn.prepareStatement(
                        "SELECT COUNT(*) FROM attendance WHERE status='Present' AND DATE(time_stamp)=CURDATE()");
                ResultSet rs = stmt.executeQuery();
                if (rs.next()) response = String.valueOf(rs.getInt(1));
                conn.close();
            } catch (Exception ignored) {}
            exchange.sendResponseHeaders(200, response.length());
            exchange.getResponseBody().write(response.getBytes());
            exchange.close();
        });

        // ✅ Save Live Face Count
        server.createContext("/saveCount", exchange -> {
            if (exchange.getRequestMethod().equalsIgnoreCase("POST")) {
                BufferedReader reader = new BufferedReader(new InputStreamReader(exchange.getRequestBody(), StandardCharsets.UTF_8));
                String faceCount = reader.readLine();

                try {
                    Connection conn = DriverManager.getConnection(DB_URL, DB_USER, DB_PASS);
                    PreparedStatement stmt = conn.prepareStatement("INSERT INTO face_log (face_count) VALUES (?)");
                    stmt.setInt(1, Integer.parseInt(faceCount));
                    stmt.executeUpdate();
                    conn.close();
                    String resp = "Saved";
                    exchange.sendResponseHeaders(200, resp.length());
                    exchange.getResponseBody().write(resp.getBytes());
                } catch (Exception e) {
                    String err = "Error: " + e.getMessage();
                    exchange.sendResponseHeaders(500, err.length());
                    exchange.getResponseBody().write(err.getBytes());
                }
                exchange.close();
            }
        });

        // ✅ Clear Face Logs API
        server.createContext("/clearLogs", exchange -> {
            try {
                Connection conn = DriverManager.getConnection(DB_URL, DB_USER, DB_PASS);
                Statement stmt = conn.createStatement();
                stmt.executeUpdate("DELETE FROM face_log");
                conn.close();
                String response = "Logs Cleared";
                exchange.sendResponseHeaders(200, response.length());
                exchange.getResponseBody().write(response.getBytes());
            } catch (Exception e) {
                String response = "Error clearing logs: " + e.getMessage();
                exchange.sendResponseHeaders(500, response.length());
                exchange.getResponseBody().write(response.getBytes());
            }
            exchange.close();
        });

        System.out.println("✅ SmartVision Server running at http://localhost:8080");
        server.start();
    }

    // ✅ Helper to parse form data
    private static Map<String, String> parseForm(String formData) throws UnsupportedEncodingException {
        Map<String, String> map = new HashMap<>();
        if (formData == null) return map;
        for (String pair : formData.split("&")) {
            String[] keyValue = pair.split("=");
            String key = URLDecoder.decode(keyValue[0], StandardCharsets.UTF_8);
            String value = URLDecoder.decode(keyValue[1], StandardCharsets.UTF_8).replace("+", " ");
            map.put(key, value);
        }
        return map;
    }
}