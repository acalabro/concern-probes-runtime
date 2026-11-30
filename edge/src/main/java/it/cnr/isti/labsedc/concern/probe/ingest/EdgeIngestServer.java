package it.cnr.isti.labsedc.concern.probe.ingest;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import it.cnr.isti.labsedc.concern.probe.EdgeProbe;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Ingest HTTP minimale dell'edge (solo JDK, com.sun.net.httpserver), con path e codici del
 * Probe Manager di Concern:
 * <pre>
 * POST /ingest/{path}        200 inviato · 400 body non valido · 401 token · 404 path · 429 limite · 503 broker
 * POST /ingest/{path}/batch  202 con il riepilogo
 * </pre>
 * L'edge non ha buffer: se il broker non risponde la richiesta riceve 503 e il mittente ritenta.
 */
public class EdgeIngestServer {

    private static final Logger log = LoggerFactory.getLogger(EdgeIngestServer.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    private final Map<String, EdgeProbe> byPath;
    private final HttpServer server;
    private final ExecutorService exec = Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "edge-ingest"); t.setDaemon(true); return t;
    });

    public EdgeIngestServer(int port, Map<String, EdgeProbe> byPath) throws IOException {
        this.byPath = byPath;
        this.server = HttpServer.create(new InetSocketAddress("0.0.0.0", port), 0);
        server.createContext("/ingest/", this::handle);
        server.setExecutor(exec);
    }

    public void start() {
        server.start();
        log.info("ingest listening on :{} for {}", server.getAddress().getPort(), byPath.keySet());
    }

    public void stop() {
        server.stop(1);
        exec.shutdownNow();
    }

    private void handle(HttpExchange ex) throws IOException {
        try (ex) {
            if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) { reply(ex, 405, Map.of("error", "use POST")); return; }
            String rest = ex.getRequestURI().getPath().substring("/ingest/".length());
            boolean batch = rest.endsWith("/batch");
            String path = batch ? rest.substring(0, rest.length() - "/batch".length()) : rest;
            EdgeProbe probe = byPath.get(path);
            if (probe == null || path.contains("/")) { reply(ex, 404, Map.of("error", "no probe with ingest path: " + path)); return; }

            String expected = probe.config().ingest.authToken;
            if (expected != null && !expected.isBlank()) {
                String auth = ex.getRequestHeaders().getFirst("Authorization");
                String given = auth != null && auth.startsWith("Bearer ") ? auth.substring(7).trim() : "";
                if (!MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), given.getBytes(StandardCharsets.UTF_8))) {
                    reply(ex, 401, Map.of("error", "invalid or missing bearer token"));
                    return;
                }
            }
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            if (batch) handleBatch(ex, probe, body); else handleOne(ex, probe, body);
        } catch (Exception e) {
            log.warn("ingest error: {}", e.getMessage());
            try { reply(ex, 500, Map.of("error", String.valueOf(e.getMessage()))); } catch (Exception ignored) { }
        }
    }

    private void handleOne(HttpExchange ex, EdgeProbe probe, String body) throws IOException {
        if (!probe.tryAcquireIngest()) { reply(ex, 429, Map.of("error", "rate limit exceeded")); return; }
        Map<String, Object> payload;
        try {
            payload = toPayload(JSON.readTree(body));
        } catch (Exception e) {
            reply(ex, 400, Map.of("error", "invalid JSON body"));
            return;
        }
        String err = probe.ingest(payload);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", err == null ? "sent" : "failed");
        if (err != null) m.put("error", err);
        reply(ex, err == null ? 200 : 503, m);
    }

    private void handleBatch(HttpExchange ex, EdgeProbe probe, String body) throws IOException {
        List<Map<String, Object>> items;
        try {
            items = JSON.readValue(body, new TypeReference<List<Map<String, Object>>>() { });
            if (items == null) throw new IllegalArgumentException();
        } catch (Exception e) {
            reply(ex, 400, Map.of("error", "body must be a JSON array of objects"));
            return;
        }
        int sent = 0, failed = 0, limited = 0;
        for (Map<String, Object> p : items) {
            if (!probe.tryAcquireIngest()) { failed++; limited++; continue; }
            if (probe.ingest(p) == null) sent++; else failed++;
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("received", items.size());
        m.put("sent", sent);
        m.put("buffered", 0);
        m.put("failed", failed);
        if (limited > 0) m.put("rateLimited", limited);
        reply(ex, 202, m);
    }

    private static Map<String, Object> toPayload(JsonNode n) {
        if (n == null || n.isMissingNode()) throw new IllegalArgumentException("empty body");
        if (n.isObject()) return JSON.convertValue(n, new TypeReference<LinkedHashMap<String, Object>>() { });
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("value", JSON.convertValue(n, Object.class));
        return m;
    }

    private static void reply(HttpExchange ex, int status, Object body) throws IOException {
        byte[] b = JSON.writeValueAsBytes(body);
        ex.getResponseHeaders().set("Content-Type", "application/json");
        ex.sendResponseHeaders(status, b.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(b); }
    }
}
