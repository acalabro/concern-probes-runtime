package it.cnr.isti.labsedc.concern.probes.source;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Genera eventi sintetici a intervallo fisso.
 * Parametri: intervalMs (1000, min 100), valueMin (0), valueMax (100).
 */
public class SyntheticSource implements SourceAdapter {

    public static final String TYPE = "synthetic";

    @Override public String type() { return TYPE; }

    @Override public String description() { return "Random values at a fixed rate, for tests"; }

    @Override public java.util.List<ParamSpec> params() {
        return java.util.List.of(
                ParamSpec.of("intervalMs", "integer", 1000, "Time between events").min(100).unit("ms").label("Interval"),
                ParamSpec.of("valueMin", "number", 0, "Lowest generated value").label("Min value"),
                ParamSpec.of("valueMax", "number", 100, "Highest generated value").label("Max value"));
    }

    @Override
    public SourceRunner create(SourceSink probe, Map<String, Object> p) {
        long   interval = Params.num(p, "intervalMs", 1000L);
        double min      = Params.dbl(p, "valueMin", 0.0);
        double max      = Params.dbl(p, "valueMax", 100.0);
        if (interval < 100) throw new IllegalArgumentException("synthetic: 'intervalMs' must be >= 100");
        if (max < min) throw new IllegalArgumentException("synthetic: 'valueMax' must be >= 'valueMin'");
        return new Runner(probe, interval, min, max);
    }

    private static final class Runner implements SourceRunner {
        private static final Logger log = LoggerFactory.getLogger(Runner.class);
        private final SourceSink probe;
        private final long intervalMs;
        private final double min, max;
        private final Random rng = new Random();
        private final ScheduledExecutorService exec = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "synthetic-src"); t.setDaemon(true); return t;
        });

        Runner(SourceSink probe, long intervalMs, double min, double max) {
            this.probe = probe; this.intervalMs = intervalMs; this.min = min; this.max = max;
        }

        @Override public void start() {
            log.info("[{}] synthetic source starting (every {}ms)", probe.probeId(), intervalMs);
            exec.scheduleAtFixedRate(() -> {
                try {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("value", min + rng.nextDouble() * (max - min));
                    m.put("ts", System.currentTimeMillis());
                    probe.accept(m, TYPE);
                } catch (Throwable t) {
                    log.warn("synthetic tick: {}", t.getMessage());
                }
            }, 0, intervalMs, TimeUnit.MILLISECONDS);
        }

        @Override public void stop() { exec.shutdownNow(); }
    }
}
