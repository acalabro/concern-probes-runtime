package it.cnr.isti.labsedc.concern.probes.source;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Raggiungibilità TCP e latenza di connessione, solo JDK.
 * Payload: host, port, reachable, latencyMs (null se irraggiungibile), error, value (latenza o -1).
 */
public class TcpCheckSource implements SourceAdapter {

    public static final String TYPE = "tcp-check";

    @Override public String type() { return TYPE; }

    @Override public String description() { return "Checks that a TCP endpoint accepts connections and measures the latency"; }

    @Override public List<ParamSpec> params() {
        return List.of(
                ParamSpec.of("host", "string", null, "Host name or address").required().label("Host"),
                ParamSpec.of("port", "integer", null, "TCP port").required().min(1).max(65535).label("Port"),
                ParamSpec.of("intervalMs", "integer", 10000, "Check interval").min(1000).unit("ms").label("Interval"),
                ParamSpec.of("timeoutMs", "integer", 3000, "Connection timeout").min(100).unit("ms").label("Timeout"));
    }

    @Override
    public SourceRunner create(SourceSink sink, Map<String, Object> p) {
        String host  = Params.required(p, "host", TYPE);
        long port    = Params.num(p, "port", -1);
        long every   = Params.num(p, "intervalMs", 10_000L);
        long timeout = Params.num(p, "timeoutMs", 3_000L);
        if (port < 1 || port > 65535) throw new IllegalArgumentException(TYPE + ": 'port' must be 1-65535");
        if (every < 1000) throw new IllegalArgumentException(TYPE + ": 'intervalMs' must be >= 1000");
        return new Runner(sink, host, (int) port, every, (int) timeout);
    }

    static Map<String, Object> check(String host, int port, int timeoutMs) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("host", host);
        m.put("port", port);
        long t0 = System.nanoTime();
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(host, port), timeoutMs);
            double ms = Math.round((System.nanoTime() - t0) / 10_000.0) / 100.0;
            m.put("reachable", true);
            m.put("latencyMs", ms);
            m.put("value", ms);
        } catch (Exception e) {
            m.put("reachable", false);
            m.put("latencyMs", null);
            m.put("error", e.getClass().getSimpleName() + ": " + e.getMessage());
            m.put("value", -1);
        }
        m.put("ts", System.currentTimeMillis());
        return m;
    }

    private static final class Runner implements SourceRunner {
        private static final Logger log = LoggerFactory.getLogger(Runner.class);
        private final SourceSink sink;
        private final String host;
        private final int port, timeoutMs;
        private final long intervalMs;
        private final ScheduledExecutorService exec = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "tcp-check-src"); t.setDaemon(true); return t;
        });

        Runner(SourceSink sink, String host, int port, long intervalMs, int timeoutMs) {
            this.sink = sink; this.host = host; this.port = port; this.intervalMs = intervalMs; this.timeoutMs = timeoutMs;
        }

        @Override public void start() {
            log.info("[{}] tcp-check {}:{} every {}ms", sink.probeId(), host, port, intervalMs);
            exec.scheduleWithFixedDelay(() -> {
                try { sink.accept(check(host, port, timeoutMs), TYPE); }
                catch (Throwable t) { log.warn("tcp-check: {}", t.getMessage()); }
            }, 0, intervalMs, TimeUnit.MILLISECONDS);
        }

        @Override public void stop() { exec.shutdownNow(); }
    }
}
