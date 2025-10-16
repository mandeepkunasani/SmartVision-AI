import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import java.io.IOException;
import java.io.OutputStream;
import java.sql.*;
import java.util.ArrayList;

public class AttendanceAPI implements HttpHandler {

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        exchange.getResponseHeaders().add("Content-Type", "application/json");

        ArrayList<String> rows = new ArrayList<>();
        try {
            Connection conn = DriverManager.getConnection(
                    SmartVisionServer.DB_URL,
                    SmartVisionServer.DB_USER,
                    SmartVisionServer.DB_PASS
            );
            Statement stmt = conn.createStatement();
            ResultSet rs = stmt.executeQuery("SELECT * FROM attendance ORDER BY time_stamp DESC");
            while (rs.next()) {
                rows.add("{\"id\":" + rs.getInt("id") +
                        ",\"name\":\"" + rs.getString("student_name") +
                        "\",\"reg\":\"" + rs.getString("student_id") +
                        "\",\"status\":\"" + rs.getString("status") +
                        "\",\"time\":\"" + rs.getString("time_stamp") + "\"}");
            }
            conn.close();
        } catch (Exception e) {
            rows.add("{\"error\":\"Cannot fetch data\"}");
        }

        String response = "[" + String.join(",", rows) + "]";
        exchange.sendResponseHeaders(200, response.length());
        OutputStream os = exchange.getResponseBody();
        os.write(response.getBytes());
        os.close();
    }
}