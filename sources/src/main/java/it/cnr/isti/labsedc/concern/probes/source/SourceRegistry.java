package it.cnr.isti.labsedc.concern.probes.source;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collections;
import java.util.Map;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.TreeMap;

/** Adapter disponibili: quelli di serie più quelli registrati via ServiceLoader. */
public class SourceRegistry {

    private static final Logger log = LoggerFactory.getLogger(SourceRegistry.class);
    private final Map<String, SourceAdapter> byType = new TreeMap<>();

    public SourceRegistry() {
        register(new SyntheticSource());
        register(new CsvFileSource());
        register(new TailFileSource());
        register(new HttpPollSource());
        register(new HostMetricsSource());
        register(new TcpCheckSource());
        register(new MqttSource());
        try {
            for (SourceAdapter a : ServiceLoader.load(SourceAdapter.class, SourceRegistry.class.getClassLoader())) {
                if (!byType.containsKey(a.type())) register(a);
            }
        } catch (ServiceConfigurationError e) {
            log.warn("source adapter discovery failed: {}", e.getMessage());
        }
        log.info("source adapters: {}", byType.keySet());
    }

    private void register(SourceAdapter a) { byType.put(a.type(), a); }

    public SourceAdapter getAdapter(String type) { return type == null ? null : byType.get(type); }

    public Map<String, SourceAdapter> all() { return Collections.unmodifiableMap(byType); }
}
