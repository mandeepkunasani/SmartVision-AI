import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;
import java.util.concurrent.Executors;

/**
 * SmartVision+ — real-time AI attendance with face recognition.
 * Serves the web app from public/ and the REST API under /api/.
 */
public class SmartVisionServer {

    private static final Path PUBLIC = Paths.get("public").toAbsolutePath().normalize();

    private static final Map<String, String> MIME = Map.ofEntries(
            Map.entry("html", "text/html; charset=utf-8"),
            Map.entry("css", "text/css; charset=utf-8"),
            Map.entry("js", "application/javascript; charset=utf-8"),
            Map.entry("json", "application/json; charset=utf-8"),
            Map.entry("bin", "application/octet-stream"),
            Map.entry("png", "image/png"),
            Map.entry("jpg", "image/jpeg"),
            Map.entry("svg", "image/svg+xml"),
            Map.entry("ico", "image/x-icon"),
            Map.entry("txt", "text/plain; charset=utf-8"));

    public static void main(String[] args) throws Exception {
        if (!Files.isDirectory(PUBLIC)) {
            System.out.println("[ERROR] Can't find the public/ folder. Run the server from the project root folder.");
            System.exit(1);
        }

        boolean dbReady = Database.init();
        if (!dbReady) {
            System.out.println("[WARN] Starting anyway: the page will load, but saving data won't work until MySQL is fixed.");
        } else {
            Demo.seedIfEmpty();
        }

        int port = Config.serverPort();
        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/api/", Api::handle);
        server.createContext("/", SmartVisionServer::serveStatic);
        server.setExecutor(Executors.newFixedThreadPool(8));
        server.start();

        System.out.println("[OK] SmartVision+ running at http://localhost:" + port);
        System.out.println("   Open it in Chrome or Edge and allow camera access.");
    }

    private static void serveStatic(HttpExchange ex) throws IOException {
        try {
            if (!"GET".equalsIgnoreCase(ex.getRequestMethod()) && !"HEAD".equalsIgnoreCase(ex.getRequestMethod())) {
                HttpUtil.send(ex, 405, "text/plain", "Method not allowed".getBytes(StandardCharsets.UTF_8));
                return;
            }
            String uri = ex.getRequestURI().getPath();
            if (uri.equals("/") || uri.isEmpty()) uri = "/index.html";

            Path file = PUBLIC.resolve(uri.substring(1)).normalize();
            if (!file.startsWith(PUBLIC) || !Files.isRegularFile(file)) {
                HttpUtil.send(ex, 404, "text/plain", ("Not found: " + uri).getBytes(StandardCharsets.UTF_8));
                return;
            }
            String name = file.getFileName().toString();
            String ext = name.contains(".") ? name.substring(name.lastIndexOf('.') + 1).toLowerCase() : "";
            byte[] data = Files.readAllBytes(file);
            ex.getResponseHeaders().set("Content-Type", MIME.getOrDefault(ext, "application/octet-stream"));
            // Models and libraries rarely change: let the browser cache them
            ex.getResponseHeaders().set("Cache-Control",
                    uri.startsWith("/models/") || uri.startsWith("/vendor/") ? "max-age=86400" : "no-cache");
            if ("HEAD".equalsIgnoreCase(ex.getRequestMethod())) {
                ex.sendResponseHeaders(200, -1);
                return;
            }
            ex.sendResponseHeaders(200, data.length);
            ex.getResponseBody().write(data);
        } catch (IOException e) {
            System.out.println("Static file error: " + e.getMessage());
        } finally {
            ex.close();
        }
    }
}
