package it.cnr.isti.labsedc.concern.probes.source;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

/**
 * Riproduce un file CSV riga per riga, un evento per record.
 * Parametri: path (obbligatorio), hasHeader (true), delimiter (","), loop (false),
 * perRowDelayMs (0), columnFilter (opzionale: emette solo quella colonna come "value").
 */
public class CsvFileSource implements SourceAdapter {

    public static final String TYPE = "csv-file";

    @Override public String type() { return TYPE; }

    @Override public String description() { return "Replays a CSV file on the host, one event per row"; }

    @Override public java.util.List<ParamSpec> params() {
        return java.util.List.of(
                ParamSpec.of("path", "path", null, "CSV file to replay (on the host running the probe)").required().label("File"),
                ParamSpec.of("hasHeader", "boolean", true, "First row holds the column names").label("Header row"),
                ParamSpec.of("delimiter", "string", ",", "Column separator").label("Delimiter"),
                ParamSpec.of("perRowDelayMs", "integer", 0, "Pause between rows (0 = as fast as possible)").min(0).unit("ms").label("Row delay"),
                ParamSpec.of("loop", "boolean", false, "Restart from the top at the end (needs a row delay)").label("Loop"),
                ParamSpec.of("columnFilter", "string", null, "Emit only this column, as 'value'").label("Only column"));
    }

    @Override
    public SourceRunner create(SourceSink probe, Map<String, Object> p) {
        String  path    = Params.required(p, "path", TYPE);
        boolean header  = Params.bool(p, "hasHeader", true);
        String  delim   = Params.str(p, "delimiter", ",");
        boolean loop    = Params.bool(p, "loop", false);
        long    delay   = Params.num(p, "perRowDelayMs", 0L);
        String  colFilt = Params.str(p, "columnFilter", null);
        if (!Files.isReadable(Path.of(path))) throw new IllegalArgumentException(TYPE + ": file not readable: " + path);
        if (loop && delay <= 0) throw new IllegalArgumentException(TYPE + ": 'loop' requires 'perRowDelayMs' > 0");
        return new Runner(probe, path, header, delim, loop, delay, colFilt);
    }

    private static final class Runner implements SourceRunner {
        private static final Logger log = LoggerFactory.getLogger(Runner.class);
        private final SourceSink probe;
        private final String path;
        private final boolean hasHeader, loop;
        private final Pattern delim;
        private final long perRowDelayMs;
        private final String columnFilter;
        private volatile boolean stopped;
        private volatile boolean finished;
        private final ExecutorService exec = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "csv-src"); t.setDaemon(true); return t;
        });

        Runner(SourceSink p, String path, boolean hasHeader, String delim,
               boolean loop, long delay, String colFilt) {
            this.probe = p; this.path = path; this.hasHeader = hasHeader;
            this.delim = Pattern.compile(Pattern.quote(delim));
            this.loop = loop; this.perRowDelayMs = delay; this.columnFilter = colFilt;
        }

        @Override public void start() {
            log.info("[{}] csv-file starting path={} loop={}", probe.probeId(), path, loop);
            exec.submit(this::run);
        }

        private void run() {
            long rows = 0;
            do {
                try (BufferedReader br = Files.newBufferedReader(Path.of(path))) {
                    String[] headers = null;
                    String line;
                    boolean first = true;
                    while (!stopped && (line = br.readLine()) != null) {
                        if (line.isBlank()) continue;
                        String[] parts = delim.split(line, -1);
                        if (hasHeader && first) { headers = parts; first = false; continue; }
                        first = false;
                        probe.accept(toPayload(parts, headers), TYPE);
                        rows++;
                        if (perRowDelayMs > 0) Thread.sleep(perRowDelayMs);
                    }
                } catch (InterruptedException ie) {
                    return;
                } catch (Exception e) {
                    log.warn("csv error: {}", e.getMessage());
                    probe.log().warn("csv-file error: " + e.getMessage());
                    try { Thread.sleep(1000); } catch (InterruptedException ie) { return; }
                }
            } while (!stopped && loop);
            if (!stopped) probe.log().info("csv-file replay completed: " + rows + " rows");
            finished = true;
        }

        @Override public boolean isFinished() { return finished; }

        private Map<String, Object> toPayload(String[] parts, String[] headers) {
            Map<String, Object> m = new LinkedHashMap<>();
            if (columnFilter != null && headers != null) {
                for (int i = 0; i < headers.length && i < parts.length; i++) {
                    if (columnFilter.equals(headers[i].trim())) { m.put("value", parts[i]); return m; }
                }
                return m;
            }
            if (headers != null) {
                for (int i = 0; i < headers.length && i < parts.length; i++) m.put(headers[i].trim(), parts[i]);
            } else {
                for (int i = 0; i < parts.length; i++) m.put("col" + i, parts[i]);
            }
            return m;
        }

        @Override public void stop() { stopped = true; exec.shutdownNow(); }
    }
}
