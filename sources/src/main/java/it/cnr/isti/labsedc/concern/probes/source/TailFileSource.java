package it.cnr.isti.labsedc.concern.probes.source;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Segue un file (come tail -F) o rilegge periodicamente un file di una riga (es. sysfs).
 * Parametri: path (obbligatorio), mode ("tail"|"poll", default "tail"),
 * pollIntervalMs (1000, min 100), fromBeginning (false).
 */
public class TailFileSource implements SourceAdapter {

    public static final String TYPE = "tail-file";

    @Override public String type() { return TYPE; }

    @Override public String description() { return "Follows a log file (tail) or re-reads a one-line file such as a sysfs sensor (poll)"; }

    @Override public java.util.List<ParamSpec> params() {
        return java.util.List.of(
                ParamSpec.of("path", "path", null, "File to read").required().label("File"),
                ParamSpec.of("mode", "enum", "tail", "tail: new lines; poll: whole file each interval").options("tail", "poll").label("Mode"),
                ParamSpec.of("pollIntervalMs", "integer", 1000, "Read interval").min(100).unit("ms").label("Interval"),
                ParamSpec.of("fromBeginning", "boolean", false, "tail mode: also emit existing lines").label("From beginning"));
    }

    @Override
    public SourceRunner create(SourceSink probe, Map<String, Object> p) {
        String  path      = Params.required(p, "path", TYPE);
        String  mode      = Params.str(p, "mode", "tail").toLowerCase();
        long    interval  = Params.num(p, "pollIntervalMs", 1000L);
        boolean fromStart = Params.bool(p, "fromBeginning", false);
        if (!mode.equals("tail") && !mode.equals("poll"))
            throw new IllegalArgumentException(TYPE + ": 'mode' must be 'tail' or 'poll'");
        if (interval < 100) throw new IllegalArgumentException(TYPE + ": 'pollIntervalMs' must be >= 100");
        return new Runner(probe, path, mode, interval, fromStart);
    }

    private static final class Runner implements SourceRunner {
        private static final Logger log = LoggerFactory.getLogger(Runner.class);
        private final SourceSink probe;
        private final String path, mode;
        private final long pollMs;
        private final boolean fromStart;
        private volatile boolean stopped;
        private String lastError;
        private final ExecutorService exec = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "tail-src"); t.setDaemon(true); return t;
        });

        Runner(SourceSink p, String path, String mode, long pollMs, boolean fromStart) {
            this.probe = p; this.path = path; this.mode = mode; this.pollMs = pollMs; this.fromStart = fromStart;
        }

        @Override public void start() {
            log.info("[{}] tail-file starting path={} mode={}", probe.probeId(), path, mode);
            exec.submit("poll".equals(mode) ? this::pollLoop : this::tailLoop);
        }

        private void pollLoop() {
            while (!stopped) {
                try {
                    String content = Files.readString(Path.of(path)).trim();
                    if (!content.isEmpty()) probe.accept(payload(content), TYPE);
                    lastError = null;
                    Thread.sleep(pollMs);
                } catch (InterruptedException ie) {
                    return;
                } catch (Exception e) {
                    report("poll: " + e.getMessage());
                    if (!sleep(pollMs)) return;
                }
            }
        }

        private void tailLoop() {
            while (!stopped) {
                try (RandomAccessFile raf = new RandomAccessFile(path, "r")) {
                    if (!fromStart) raf.seek(raf.length());
                    lastError = null;
                    while (!stopped) {
                        if (raf.length() < raf.getFilePointer()) raf.seek(0);   // file troncato/ruotato
                        String line = raf.readLine();
                        if (line == null) { Thread.sleep(pollMs); continue; }
                        // RandomAccessFile.readLine legge ISO-8859-1: si ricodifica in UTF-8.
                        line = new String(line.getBytes(StandardCharsets.ISO_8859_1), StandardCharsets.UTF_8);
                        if (!line.isBlank()) probe.accept(payload(line), TYPE);
                    }
                } catch (InterruptedException ie) {
                    return;
                } catch (Exception e) {
                    report("tail: " + e.getMessage());
                    if (!sleep(pollMs)) return;
                }
            }
        }

        private Map<String, Object> payload(String value) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("value", value);
            m.put("ts", System.currentTimeMillis());
            return m;
        }

        /** Registra un errore nel log della probe solo quando cambia, per non riempirlo. */
        private void report(String msg) {
            log.warn("[{}] {}", probe.probeId(), msg);
            if (!msg.equals(lastError)) probe.log().warn("tail-file " + msg);
            lastError = msg;
        }

        private boolean sleep(long ms) {
            try { Thread.sleep(ms); return true; }
            catch (InterruptedException ie) { Thread.currentThread().interrupt(); return false; }
        }

        @Override public void stop() { stopped = true; exec.shutdownNow(); }
    }
}
