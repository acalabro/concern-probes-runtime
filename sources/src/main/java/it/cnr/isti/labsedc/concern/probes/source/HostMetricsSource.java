package it.cnr.isti.labsedc.concern.probes.source;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.lang.management.ManagementFactory;
import java.lang.management.OperatingSystemMXBean;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Metriche dell'host su cui gira la probe, solo con il JDK: CPU, memoria, disco.
 * Payload: cpuPct, loadAverage, memUsedPct, memUsedMB, memTotalMB, diskUsedPct, diskFreeMB,
 * value (= la metrica scelta con {@code metric}).
 */
public class HostMetricsSource implements SourceAdapter {

    public static final String TYPE = "host-metrics";

    @Override public String type() { return TYPE; }

    @Override public String description() { return "CPU, memory and disk usage of the host running the probe"; }

    @Override public List<ParamSpec> params() {
        return List.of(
                ParamSpec.of("intervalMs", "integer", 5000, "Sampling interval").min(1000).unit("ms").label("Interval"),
                ParamSpec.of("diskPath", "path", "/", "Filesystem to measure").label("Disk path"),
                ParamSpec.of("metric", "enum", "cpuPct", "Metric copied into 'value'")
                        .options("cpuPct", "memUsedPct", "diskUsedPct", "loadAverage").label("Main metric"));
    }

    @Override
    public SourceRunner create(SourceSink sink, Map<String, Object> p) {
        long interval = Params.num(p, "intervalMs", 5000L);
        String disk   = Params.str(p, "diskPath", "/");
        String metric = Params.str(p, "metric", "cpuPct");
        if (interval < 1000) throw new IllegalArgumentException(TYPE + ": 'intervalMs' must be >= 1000");
        if (!List.of("cpuPct", "memUsedPct", "diskUsedPct", "loadAverage").contains(metric))
            throw new IllegalArgumentException(TYPE + ": unknown metric '" + metric + "'");
        return new Runner(sink, interval, disk, metric);
    }

    /** Un campione delle metriche (usato anche dai test). */
    static Map<String, Object> sample(String diskPath) {
        Map<String, Object> m = new LinkedHashMap<>();
        OperatingSystemMXBean os = ManagementFactory.getOperatingSystemMXBean();
        double cpu = -1, memTotal = -1, memFree = -1;
        if (os instanceof com.sun.management.OperatingSystemMXBean sun) {
            cpu = sun.getCpuLoad();
            memTotal = sun.getTotalMemorySize();
            memFree = sun.getFreeMemorySize();
        }
        m.put("cpuPct", cpu >= 0 ? round(cpu * 100) : null);
        m.put("loadAverage", os.getSystemLoadAverage() >= 0 ? round(os.getSystemLoadAverage()) : null);
        if (memTotal > 0) {
            m.put("memTotalMB", Math.round(memTotal / 1048576));
            m.put("memUsedMB", Math.round((memTotal - memFree) / 1048576));
            m.put("memUsedPct", round((memTotal - memFree) * 100 / memTotal));
        }
        File f = new File(diskPath);
        if (f.exists() && f.getTotalSpace() > 0) {
            double total = f.getTotalSpace(), usable = f.getUsableSpace();
            m.put("diskFreeMB", Math.round(usable / 1048576));
            m.put("diskUsedPct", round((total - usable) * 100 / total));
        }
        return m;
    }

    private static double round(double v) { return Math.round(v * 100) / 100.0; }

    private static final class Runner implements SourceRunner {
        private static final Logger log = LoggerFactory.getLogger(Runner.class);
        private final SourceSink sink;
        private final long intervalMs;
        private final String diskPath, metric;
        private final ScheduledExecutorService exec = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "host-metrics-src"); t.setDaemon(true); return t;
        });

        Runner(SourceSink sink, long intervalMs, String diskPath, String metric) {
            this.sink = sink; this.intervalMs = intervalMs; this.diskPath = diskPath; this.metric = metric;
        }

        @Override public void start() {
            log.info("[{}] host-metrics every {}ms", sink.probeId(), intervalMs);
            exec.scheduleAtFixedRate(() -> {
                try {
                    Map<String, Object> m = sample(diskPath);
                    m.put("value", m.get(metric));
                    m.put("ts", System.currentTimeMillis());
                    sink.accept(m, TYPE);
                } catch (Throwable t) {
                    log.warn("host-metrics: {}", t.getMessage());
                }
            }, 0, intervalMs, TimeUnit.MILLISECONDS);
        }

        @Override public void stop() { exec.shutdownNow(); }
    }
}
