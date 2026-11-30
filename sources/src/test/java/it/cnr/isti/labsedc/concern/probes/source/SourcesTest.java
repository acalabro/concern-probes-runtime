package it.cnr.isti.labsedc.concern.probes.source;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class SourcesTest {

    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    /** Sink che raccoglie i payload. */
    static final class Collect implements SourceSink, SourceLog {
        final List<Map<String, Object>> got = new ArrayList<>();
        final List<String> logs = new ArrayList<>();
        @Override public synchronized void accept(Map<String, Object> p, String l) { got.add(p); }
        @Override public String probeId() { return "t"; }
        @Override public SourceLog log() { return this; }
        @Override public void info(String m)  { logs.add(m); }
        @Override public void warn(String m)  { logs.add(m); }
        @Override public void error(String m) { logs.add(m); }
        synchronized int size() { return got.size(); }
    }

    @Test
    public void registryHasAllBuiltinsAndAllRunOnTheEdge() {
        SourceRegistry r = new SourceRegistry();
        assertEquals(List.of("csv-file", "host-metrics", "http-poll", "mqtt", "synthetic", "tail-file", "tcp-check"),
                new ArrayList<>(r.all().keySet()));
        r.all().values().forEach(a -> assertTrue(a.type(), a.edgeSupported()));
    }

    @Test
    public void csvReplayFinishes() throws Exception {
        File f = tmp.newFile("a.csv");
        Files.writeString(f.toPath(), "x,y\n1,2\n3,4\n", StandardCharsets.UTF_8);
        Collect c = new Collect();
        SourceRunner r = new CsvFileSource().create(c, Map.of("path", f.getAbsolutePath()));
        r.start();
        for (int i = 0; i < 50 && !r.isFinished(); i++) Thread.sleep(20);
        r.stop();
        assertTrue(r.isFinished());
        assertEquals(2, c.size());
        assertEquals("3", c.got.get(1).get("x"));
    }

    @Test
    public void tcpCheckReportsReachability() throws Exception {
        try (ServerSocket s = new ServerSocket(0)) {
            Map<String, Object> ok = TcpCheckSource.check("127.0.0.1", s.getLocalPort(), 1000);
            assertEquals(true, ok.get("reachable"));
        }
        Map<String, Object> ko = TcpCheckSource.check("127.0.0.1", 1, 300);
        assertEquals(false, ko.get("reachable"));
        assertEquals(-1, ko.get("value"));
    }

    @Test
    public void mqttPayloads() {
        Map<String, Object> o = MqttSource.toPayload("s/1", "{\"value\": 3, \"u\": \"C\"}".getBytes(StandardCharsets.UTF_8));
        assertEquals(3, o.get("value"));
        assertEquals("s/1", o.get("mqttTopic"));
        assertEquals("on", MqttSource.toPayload("s/2", "on".getBytes(StandardCharsets.UTF_8)).get("value"));
    }

    @Test
    public void hostMetricsSample() {
        Map<String, Object> m = HostMetricsSource.sample("/");
        assertTrue(m.toString(), m.containsKey("memUsedPct") && m.containsKey("diskUsedPct"));
    }
}
