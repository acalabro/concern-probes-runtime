package it.cnr.isti.labsedc.concern.probe;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import it.cnr.isti.labsedc.concern.probe.ingest.EdgeIngestServer;
import it.cnr.isti.labsedc.concern.probe.model.EdgeProbeConfig;
import it.cnr.isti.labsedc.concern.probes.source.SourceRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Runtime edge: esegue una o più probe esportate dal Probe Manager di Concern.
 *
 * <pre>
 * java -jar concern-probe-edge.jar [probe.yaml | directory]   (default: config/probes/, poi probe.yaml)
 * </pre>
 * Variabili d'ambiente: BROKER_URL, BROKER_USER, BROKER_PASSWORD (sovrascrivono il broker di tutte
 * le probe), PROBE_NODE_ID (default: hostname), INGEST_PORT (default 8282), più quelle citate nei
 * YAML come ${env.*}.
 *
 * Termina da solo quando nessuna probe ha più lavoro (es. replay CSV finito e niente ingest).
 */
public class EdgeProbeMain {

    private static final Logger log = LoggerFactory.getLogger(EdgeProbeMain.class);
    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory());

    public static void main(String[] args) throws Exception {
        Path target = args.length > 0 ? Path.of(args[0])
                : Files.isDirectory(Path.of("config/probes")) ? Path.of("config/probes") : Path.of("probe.yaml");
        List<EdgeProbeConfig> configs = load(target);
        if (configs.isEmpty()) {
            log.error("No probe definition found in {}. Exiting.", target.toAbsolutePath());
            System.exit(1);
        }

        String nodeId = env("PROBE_NODE_ID");
        if (nodeId == null) {
            try { nodeId = InetAddress.getLocalHost().getHostName(); }
            catch (Exception e) { nodeId = "edge-node"; }
        }
        log.info("Concern edge runtime: node {} with {} probe(s) from {}", nodeId, configs.size(), target);

        String brokerUrl = env("BROKER_URL"), brokerUser = System.getenv("BROKER_USER"), brokerPass = System.getenv("BROKER_PASSWORD");
        SourceRegistry sources = new SourceRegistry();
        List<EdgeProbe> probes = new ArrayList<>();
        Map<String, EdgeProbe> byPath = new LinkedHashMap<>();
        for (EdgeProbeConfig c : configs) {
            if (c.broker == null) c.broker = new EdgeProbeConfig.BrokerConfig();
            if (brokerUrl != null) c.broker.url = brokerUrl;
            if (brokerUser != null) c.broker.username = brokerUser;
            if (brokerPass != null) c.broker.password = brokerPass;
            if (c.source == null && !c.hasIngest()) {
                log.error("probe {} has neither a source nor an ingest endpoint: skipped", c.id);
                continue;
            }
            try {
                EdgeProbe p = new EdgeProbe(c, nodeId, sources);
                if (c.hasIngest()) {
                    String path = c.ingestPath();
                    if (byPath.containsKey(path)) {
                        log.error("probe {}: ingest path '{}' already used: skipped", c.id, path);
                        continue;
                    }
                    byPath.put(path, p);
                }
                probes.add(p);
            } catch (Exception e) {
                log.error("probe {} not started: {}", c.id, e.getMessage());
            }
        }
        if (probes.isEmpty()) {
            log.error("No runnable probe. Exiting.");
            System.exit(1);
        }

        EdgeIngestServer ingest = null;
        if (!byPath.isEmpty()) {
            int port = Integer.parseInt(env("INGEST_PORT") != null ? env("INGEST_PORT") : "8282");
            ingest = new EdgeIngestServer(port, byPath);
        }
        EdgeIngestServer server = ingest;
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            log.info("Shutting down edge runtime...");
            if (server != null) server.stop();
            probes.forEach(EdgeProbe::stop);
        }, "edge-shutdown"));

        for (EdgeProbe p : probes) {
            try { p.start(); }
            catch (Exception e) { log.error("probe {} failed to start: {}", p.probeId(), e.getMessage()); }
        }
        if (server != null) server.start();

        while (!Thread.currentThread().isInterrupted()) {
            if (probes.stream().allMatch(EdgeProbe::isDone)) {
                log.info("All probes finished. Exiting.");
                break;
            }
            Thread.sleep(1000);
        }
        probes.forEach(EdgeProbe::stop);
    }

    /** Un file YAML o tutti i *.yaml / *.yml di una directory. */
    static List<EdgeProbeConfig> load(Path target) throws Exception {
        List<Path> files = new ArrayList<>();
        if (Files.isDirectory(target)) {
            try (Stream<Path> s = Files.list(target)) {
                s.filter(p -> p.toString().endsWith(".yaml") || p.toString().endsWith(".yml"))
                 .filter(Files::isRegularFile).sorted().forEach(files::add);
            }
        } else if (Files.isRegularFile(target)) {
            files.add(target);
        }
        List<EdgeProbeConfig> out = new ArrayList<>();
        for (Path f : files) {
            try {
                EdgeProbeConfig c = YAML.readValue(f.toFile(), EdgeProbeConfig.class);
                if (c.id == null || c.id.isBlank()) c.id = f.getFileName().toString().replaceAll("\\.ya?ml$", "");
                out.add(c);
                log.info("Loaded probe: id={} type={} from {}", c.id, c.probeType, f.getFileName());
            } catch (Exception e) {
                log.error("Invalid probe file {}: {}", f, e.getMessage());
            }
        }
        return out;
    }

    private static String env(String k) {
        String v = System.getenv(k);
        return v == null || v.isBlank() ? null : v.trim();
    }
}
