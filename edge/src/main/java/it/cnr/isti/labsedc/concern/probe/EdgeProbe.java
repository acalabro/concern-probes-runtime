package it.cnr.isti.labsedc.concern.probe;

import it.cnr.isti.labsedc.concern.event.ConcernBaseEvent;
import it.cnr.isti.labsedc.concern.probe.jms.EdgePublisher;
import it.cnr.isti.labsedc.concern.probe.model.EdgeProbeConfig;
import it.cnr.isti.labsedc.concern.probe.util.EdgeEventBuilder;
import it.cnr.isti.labsedc.concern.probe.util.EdgePlaceholderResolver;
import it.cnr.isti.labsedc.concern.probes.source.SourceAdapter;
import it.cnr.isti.labsedc.concern.probes.source.SourceLog;
import it.cnr.isti.labsedc.concern.probes.source.SourceRegistry;
import it.cnr.isti.labsedc.concern.probes.source.SourceRunner;
import it.cnr.isti.labsedc.concern.probes.source.SourceSink;
import jakarta.jms.JMSException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Una probe in esecuzione sull'edge: sorgente (dal modulo comune concern-probe-sources),
 * costruzione dell'evento e publisher JMS. Le sorgenti pubblicano bloccando e ritentando;
 * l'ingest HTTP fa un solo tentativo (503 se il broker non risponde).
 */
public class EdgeProbe implements SourceSink, SourceLog {

    private static final Logger log = LoggerFactory.getLogger(EdgeProbe.class);

    private final EdgeProbeConfig  cfg;
    private final EdgePublisher    publisher;
    private final EdgeEventBuilder builder;
    private final SourceRunner     runner;
    private final RateLimiter      limiter;
    private final AtomicLong       produced = new AtomicLong();

    public EdgeProbe(EdgeProbeConfig cfg, String nodeId, SourceRegistry sources) {
        this.cfg = cfg;
        EdgePlaceholderResolver r = new EdgePlaceholderResolver(Map.of(), Map.of("probe.id", cfg.id, "node", nodeId));
        EdgeProbeConfig.BrokerConfig b = cfg.broker != null ? cfg.broker : new EdgeProbeConfig.BrokerConfig();
        b.url                = r.resolve(b.url);
        b.username           = r.resolve(b.username);
        b.password           = r.resolve(b.password);
        b.keyStorePassword   = r.resolve(b.keyStorePassword);
        b.trustStorePassword = r.resolve(b.trustStorePassword);
        if (b.url == null || b.url.isBlank() || b.url.contains("${"))
            throw new IllegalArgumentException("broker.url not set for probe " + cfg.id + " (set BROKER_URL)");
        if (b.topic == null || b.topic.isBlank()) b.topic = "DROOLS-InstanceOne";
        cfg.broker = b;
        if (cfg.ingest != null) cfg.ingest.authToken = r.resolveOrNull(cfg.ingest.authToken);

        this.publisher = new EdgePublisher(b, cfg.id, cfg.probeType, nodeId);
        this.builder   = new EdgeEventBuilder(cfg, nodeId);

        if (cfg.source != null && cfg.source.type != null) {
            SourceAdapter a = sources.getAdapter(cfg.source.type);
            if (a == null) throw new IllegalArgumentException("unknown source type '" + cfg.source.type
                    + "' for probe " + cfg.id + ", available: " + sources.all().keySet());
            Map<String, Object> params = new LinkedHashMap<>();
            if (cfg.source.config != null) cfg.source.config.forEach((k, v) ->
                    params.put(k, v instanceof String s && s.contains("${") ? r.resolve(s) : v));
            this.runner = a.create(this, params);
        } else {
            this.runner = null;
        }
        int limit = cfg.ingest != null ? cfg.ingest.rateLimitPerSecond : 0;
        this.limiter = limit > 0 ? new RateLimiter(limit) : null;
    }

    public void start() {
        if (runner != null) runner.start();
        log.info("probe {} ({}) started: source={} ingest={} → {} topic {}", cfg.id, cfg.probeType,
                cfg.source != null ? cfg.source.type : "none", cfg.hasIngest() ? "/ingest/" + cfg.ingestPath() : "no",
                cfg.broker.url, cfg.broker.topic);
    }

    public void stop() {
        if (runner != null) try { runner.stop(); } catch (Exception ignored) { }
        publisher.close();
    }

    /** True se la probe non ha più nulla da fare: sorgente finita e nessun ingest. */
    public boolean isDone() {
        return !cfg.hasIngest() && (runner == null || runner.isFinished());
    }

    // ── SourceSink: eventi dalla sorgente ─────────────────────────────────

    @Override
    public void accept(Map<String, Object> payload, String sourceLabel) {
        produced.incrementAndGet();
        ConcernBaseEvent<String> e = builder.build(payload, sourceLabel);
        publisher.send(e);
    }

    @Override public String probeId() { return cfg.id; }
    @Override public SourceLog log() { return this; }
    @Override public void info(String m)  { log.info("[{}] {}", cfg.id, m); }
    @Override public void warn(String m)  { log.warn("[{}] {}", cfg.id, m); }
    @Override public void error(String m) { log.error("[{}] {}", cfg.id, m); }

    // ── ingest HTTP ───────────────────────────────────────────────────────

    /** @return null se inviato, altrimenti il motivo del fallimento. */
    public String ingest(Map<String, Object> payload) {
        produced.incrementAndGet();
        try {
            publisher.trySend(builder.build(payload, EdgeEventBuilder.SOURCE_HTTP_INGEST));
            return null;
        } catch (JMSException e) {
            log.warn("[{}] ingest delivery failed: {}", cfg.id, e.getMessage());
            return e.getMessage() != null ? e.getMessage() : "broker unreachable";
        }
    }

    public boolean tryAcquireIngest() { return limiter == null || limiter.tryAcquire(); }

    public EdgeProbeConfig config() { return cfg; }

    private static final class RateLimiter {
        private final int limit;
        private long windowStart = System.currentTimeMillis();
        private int used;
        RateLimiter(int limit) { this.limit = limit; }
        synchronized boolean tryAcquire() {
            long now = System.currentTimeMillis();
            if (now - windowStart >= 1000) { windowStart = now; used = 0; }
            if (used >= limit) return false;
            used++;
            return true;
        }
    }
}
