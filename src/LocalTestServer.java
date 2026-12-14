import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Локальный HTTP-сервер на порту 8080 для демонстрации прогресса, повторов и ошибок без интернета.
 */
public class LocalTestServer {
    private final HttpServer server;
    private final ExecutorService executor;
    private final int port;
    private final AtomicInteger archiveAttempts = new AtomicInteger(0);

    public LocalTestServer() throws IOException {
        port = 8080;
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        executor = Executors.newFixedThreadPool(6);
        server.setExecutor(executor);
        server.createContext("/", new DemoHandler());
    }

    public void start() {
        server.start();
    }

    public void stop() {
        server.stop(0);
        executor.shutdownNow();
    }

    /**
     * Записывает список тестовых URL локального сервера в файл.
     */
    public void writeDemoUrlsFile(Path path) throws IOException {
        String base = "http://127.0.0.1:" + port + "/";
        List<String> lines = new ArrayList<>();
        lines.add(base + "lecture.pdf");
        lines.add(base + "video.bin");
        lines.add(base + "archive.zip");
        lines.add(base + "photos.bin");
        lines.add(base + "missing.txt");
        Files.write(path, lines, StandardCharsets.UTF_8);
    }

    private void sendData(HttpExchange exchange, int sizeBytes, long delayMs) throws IOException {
        exchange.sendResponseHeaders(200, sizeBytes);
        byte[] chunk = new byte[16 * 1024];
        int sent = 0;
        try (OutputStream out = exchange.getResponseBody()) {
            while (sent < sizeBytes) {
                int len = chunk.length;
                if (sizeBytes - sent < len) {
                    len = sizeBytes - sent;
                }
                out.write(chunk, 0, len);
                out.flush();
                sent += len;
                try {
                    Thread.sleep(delayMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
    }

    private class DemoHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            String path = exchange.getRequestURI().getPath();
            if (path.equals("/lecture.pdf")) {
                sendData(exchange, 400 * 1024, 40);
            } else if (path.equals("/video.bin")) {
                sendData(exchange, 1200 * 1024, 60);
            } else if (path.equals("/photos.bin")) {
                sendData(exchange, 500 * 1024, 50);
            } else if (path.equals("/archive.zip")) {
                if (archiveAttempts.incrementAndGet() <= 2) {
                    sendError(exchange, 503, "Server busy");
                } else {
                    sendData(exchange, 300 * 1024, 30);
                }
            } else {
                sendError(exchange, 404, "Not found");
            }
        }
    }

    private void sendError(HttpExchange exchange, int code, String text) throws IOException {
        byte[] body = text.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(code, body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }
}
