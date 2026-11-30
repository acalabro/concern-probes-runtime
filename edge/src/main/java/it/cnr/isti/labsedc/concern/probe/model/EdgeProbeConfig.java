package it.cnr.isti.labsedc.concern.probe.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.HashMap;
import java.util.Map;

/**
 * Definizione di una probe letta dal runtime edge: stesso YAML di ProbeDefinition nel
 * Probe Manager di Concern (export Docker/JAR). I campi che l'edge non usa (buffer,
 * deployment, autoStart, …) sono ignorati.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class EdgeProbeConfig {

    public String id;
    public String name;
    public String probeType;

    public BrokerConfig    broker        = new BrokerConfig();
    /** Sorgente attiva opzionale: una probe può avere solo l'ingest HTTP. */
    public SourceConfig    source;
    /** Ingest HTTP opzionale (POST /ingest/{path}). */
    public IngestConfig    ingest;
    public EventTemplate   eventTemplate = new EventTemplate();

    public boolean hasIngest() { return ingest != null && ingest.enabled; }

    public String ingestPath() {
        if (!hasIngest()) return null;
        return ingest.path != null && !ingest.path.isBlank() ? ingest.path : probeType;
    }

    // ---------- nested ----------

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class BrokerConfig {
        public String  url;
        public String  topic             = "DROOLS-InstanceOne";
        public String  username          = "system";
        public String  password          = "manager";
        public boolean ssl               = false;
        public String  keyStore;
        public String  keyStorePassword;
        public String  trustStore;
        public String  trustStorePassword;
        public String  trustedPackages   =
            "it.cnr.isti.labsedc.concern,java.lang,java.util,javax.security";
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class SourceConfig {
        public String              type;
        public Map<String, Object> config = new HashMap<>();
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class IngestConfig {
        public boolean enabled = true;
        public String  path;
        /** Ammette ${env.*}: con l'export il token sta in .env. */
        public String  authToken;
        public int     rateLimitPerSecond = 0;
        /** passthrough (default) o template (applica eventTemplate.propertyPayload). */
        public String  payloadMode = "passthrough";
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class EventTemplate {
        public String              name            = "ProbeEvent";
        public String              destinationId   = "Monitoring";
        public String              sessionId;
        public String              cepType         = "DROOLS";
        /** senderID dell'evento: default ${probe.id}; ${node} per attribuire al nodo. */
        public String              senderId        = "${probe.id}";
        public String              dataField;
        public Map<String, String> propertyPayload = new HashMap<>();
    }
}
