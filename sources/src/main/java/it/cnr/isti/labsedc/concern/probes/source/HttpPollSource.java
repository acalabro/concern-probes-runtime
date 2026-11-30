package it.cnr.isti.labsedc.concern.probes.source;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Interroga periodicamente un URL ed emette un evento per risposta.
 * Parametri: url (obbligatorio), intervalMs (5000, min 100), method ("GET"), body, headers (mappa),
 * responseFormat ("json"|"text"), jsonPath (percorso puntato nella risposta JSON), timeoutMs (10000).
 */
public class HttpPollSource implements SourceAdapter {

    public static final String TYPE = "http-poll";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Override public String type() { return TYPE; }

    @Override public String description() { return "Polls a URL periodically and emits the response (or one JSON field)"; }

    @Override public java.util.List<ParamSpec> params() {
        return java.util.List.of(
                ParamSpec.of("url", "url", null, "Endpoint to poll").required().label("URL"),
                ParamSpec.of("intervalMs", "integer", 5000, "Polling interval").min(100).unit("ms").label("Interval"),
                ParamSpec.of("method", "enum", "GET", "HTTP method").options("GET", "POST").label("Method"),
                ParamSpec.of("responseFormat", "enum", "json", "How to read the response").options("json", "text").label("Format"),
                ParamSpec.of("jsonPath", "string", null, "Dotted path of the field to emit as 'value', e.g. data.temp").label("JSON path"),
                ParamSpec.of("timeoutMs", "integer", 10000, "Request timeout").min(100).unit("ms").label("Timeout"),
                ParamSpec.of("headers", "map", null, "Extra request headers").label("Headers"),
                ParamSpec.of("body", "string", null, "Request body (POST)").label("Body"));
    }

    @Override
    public SourceRunner create(SourceSink probe, Map<String, Object> p) {
        String url      = Params.required(p, "url", TYPE);
        long   interval = Params.num(p, "intervalMs", 5000L);
        String method   = Params.str(p, "method", "GET").toUpperCase();
        String body     = Params.str(p, "body", null);
        Map<String, String> headers = Params.map(p, "headers");
        String format   = Params.str(p, "responseFormat", "json").toLowerCase();
        String jsonPath = Params.str(p, "jsonPath", null);
        long   timeout  = Params.num(p, "timeoutMs", 10_000L);
        if (interval < 100) throw new IllegalArgumentException(TYPE + ": 'intervalMs' must be >= 100");
        URI uri = URI.create(url);
        if (uri.getScheme() == null || !uri.getScheme().startsWith("http"))
            throw new IllegalArgumentException(TYPE + ": 'url' must be http(s)");
        return new Runner(probe, uri, interval, method, body, headers, format, jsonPath, timeout);
    }

    private static final class Runner implements SourceRunner {
        private static final Logger log = LoggerFactory.getLogger(Runner.class);
        private final SourceSink probe;
        private final URI url;
        private final String method, body, format, jsonPath;
        private final Map<String, String> headers;
        private final HttpClient client;
        private final Duration timeout;
        private final long intervalMs;
        private String lastError;
        private final ScheduledExecutorService exec = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "http-poll-src"); t.setDaemon(true); return t;
        });

        Runner(SourceSink probe, URI url, long intervalMs, String method, String body,
               Map<String, String> headers, String format, String jsonPath, long timeoutMs) {
            this.probe = probe; this.url = url; this.intervalMs = intervalMs;
            this.method = method; this.body = body; this.headers = headers;
            this.format = format; this.jsonPath = jsonPath;
            this.timeout = Duration.ofMillis(timeoutMs);
            this.client  = HttpClient.newBuilder().connectTimeout(this.timeout).build();
        }

        @Override public void start() {
            log.info("[{}] http-poll starting url={} every {}ms", probe.probeId(), url, intervalMs);
            exec.scheduleWithFixedDelay(this::tick, 0, intervalMs, TimeUnit.MILLISECONDS);
        }

        private void tick() {
            try {
                HttpRequest.Builder rb = HttpRequest.newBuilder().uri(url).timeout(timeout);
                headers.forEach(rb::header);
                rb.method(method, body != null ? HttpRequest.BodyPublishers.ofString(body)
                                                : HttpRequest.BodyPublishers.noBody());
                HttpResponse<String> resp = client.send(rb.build(), HttpResponse.BodyHandlers.ofString());
                if (resp.statusCode() / 100 != 2) {
                    report("non-2xx response " + resp.statusCode());
                    return;
                }
                lastError = null;
                probe.accept(toPayload(resp.body()), TYPE);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
            } catch (Throwable t) {
                report("error: " + t.getMessage());
            }
        }

        private void report(String msg) {
            log.warn("[{}] http-poll {}", probe.probeId(), msg);
            if (!msg.equals(lastError)) probe.log().warn("http-poll " + msg);
            lastError = msg;
        }

        @SuppressWarnings("unchecked")
        private Map<String, Object> toPayload(String bodyStr) {
            Map<String, Object> out = new LinkedHashMap<>();
            if ("text".equals(format)) { out.put("value", bodyStr); return out; }
            try {
                JsonNode root = MAPPER.readTree(bodyStr);
                if (jsonPath != null && !jsonPath.isBlank()) {
                    JsonNode node = root;
                    for (String part : jsonPath.split("\\.")) node = node == null ? null : node.get(part);
                    out.put("value", node == null ? null : node.isValueNode() ? node.asText() : node.toString());
                } else if (root.isObject()) {
                    out = MAPPER.convertValue(root, LinkedHashMap.class);
                } else {
                    out.put("value", root.isValueNode() ? root.asText() : root.toString());
                }
            } catch (Exception e) {
                out.put("value", bodyStr);
                out.put("_parseError", e.getMessage());
            }
            return out;
        }

        @Override public void stop() { exec.shutdownNow(); }
    }
}
