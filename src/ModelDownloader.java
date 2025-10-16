import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.URL;
import javax.net.ssl.HttpsURLConnection;

public class ModelDownloader {
    public static void main(String[] args) {
        try {
            String modelUrl = "https://github.com/abhiTronix/RelayCam/releases/download/v1.0/yolov5n-face.onnx";
            String savePath = "models/yolov5n-face.onnx";

            System.out.println("⏳ Downloading YOLO model, please wait...");

            URL url = new URL(modelUrl);
            HttpsURLConnection connection = (HttpsURLConnection) url.openConnection();
            connection.setRequestProperty("User-Agent", "Mozilla/5.0");
            InputStream in = connection.getInputStream();
            FileOutputStream out = new FileOutputStream(savePath);

            byte[] buffer = new byte[4096];
            int bytesRead;
            while ((bytesRead = in.read(buffer)) != -1) {
                out.write(buffer, 0, bytesRead);
            }

            out.close();
            in.close();
            System.out.println("✅ YOLO model downloaded successfully to: " + savePath);
        } catch (Exception e) {
            System.out.println("❌ Download failed: " + e.getMessage());
        }
    }
}