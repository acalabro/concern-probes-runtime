package it.cnr.isti.labsedc.concern.probe.util;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import it.cnr.isti.labsedc.concern.cep.CepType;
import it.cnr.isti.labsedc.concern.event.ConcernBaseEvent;
import it.cnr.isti.labsedc.concern.probe.model.EdgeProbeConfig;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Costruisce un ConcernBaseEvent&lt;String&gt; dal payload grezzo, con la stessa logica di
 * EventBuilder nel Probe Manager di Concern:
 * <ul>
 *   <li>property JSON con schemaVersion, probeId, probeType, probeNode, producedAt, source, payload</li>
 *   <li>senderID da eventTemplate.senderId (default ${probe.id}), così le violazioni vanno alla probe</li>
 *   <li>propertyPayload applicata all'ingest solo con payloadMode=template, alle sorgenti se definita</li>
 *   <li>data mai null: se dataField non si risolve vale il payload serializzato</li>
 * </ul>
 */
public class EdgeEventBuilder {

    public static final String SOURCE_HTTP_INGEST = "http-ingest";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final EdgeProbeConfig config;
    private final String          nodeId;
    private final Map<String, String> vars;

    public EdgeEventBuilder(EdgeProbeConfig config, String nodeId) {
        this.config = config;
        this.nodeId = nodeId;
        this.vars   = Map.of("probe.id", config.id != null ? config.id : "", "node", nodeId);
    }

    public ConcernBaseEvent<String> build(Map<String, Object> rawPayload, String sourceLabel) {
        long now = System.currentTimeMillis();
        EdgeProbeConfig.EventTemplate t = config.eventTemplate != null ? config.eventTemplate : new EdgeProbeConfig.EventTemplate();

        Map<String, Object> payload = mappingApplies(sourceLabel) ? applyMapping(rawPayload) : safe(rawPayload);

        Map<String, Object> property = new LinkedHashMap<>();
        property.put("schemaVersion", "1.0");
        property.put("probeId",       config.id);
        property.put("probeType",     config.probeType);
        property.put("probeNode",     nodeId);
        property.put("producedAt",    now);
        property.put("source",        sourceLabel);
        property.put("payload",       payload);

        String propertyJson;
        try {
            propertyJson = MAPPER.writeValueAsString(property);
        } catch (JsonProcessingException e) {
            propertyJson = "{\"schemaVersion\":\"1.0\",\"_error\":\"serialization failed\"}";
        }

        EdgePlaceholderResolver r = new EdgePlaceholderResolver(payload, vars);
        String eventName = orDefault(r.resolve(t.name), "ProbeEvent");
        String dest      = orDefault(r.resolve(t.destinationId), "Monitoring");
        String sid       = t.sessionId != null ? r.resolve(t.sessionId) : UUID.randomUUID().toString();
        String sender    = orDefault(r.resolveOrNull(t.senderId != null ? t.senderId : "${probe.id}"),
                                     config.id != null ? config.id : nodeId);

        String data = t.dataField != null ? r.resolveOrNull(t.dataField) : null;
        if (data == null || data.isEmpty()) {
            try { data = MAPPER.writeValueAsString(payload); }
            catch (Exception ignored) { data = payload.toString(); }
        }

        CepType cep = CepType.DROOLS;
        if (t.cepType != null) {
            try { cep = CepType.valueOf(t.cepType.trim().toUpperCase()); }
            catch (IllegalArgumentException ignored) { /* default DROOLS */ }
        }

        return new ConcernBaseEvent<>(now, sender, dest, sid, "noChecksum",
                                      eventName, data, cep, false, propertyJson);
    }

    private boolean mappingApplies(String sourceLabel) {
        Map<String, String> m = config.eventTemplate != null ? config.eventTemplate.propertyPayload : null;
        if (m == null || m.isEmpty()) return false;
        if (SOURCE_HTTP_INGEST.equals(sourceLabel))
            return config.ingest != null && "template".equalsIgnoreCase(config.ingest.payloadMode);
        return true;
    }

    private Map<String, Object> applyMapping(Map<String, Object> raw) {
        EdgePlaceholderResolver r = new EdgePlaceholderResolver(safe(raw), vars);
        Map<String, Object> out = new LinkedHashMap<>();
        config.eventTemplate.propertyPayload.forEach((k, v) -> out.put(k, r.resolveOrNull(v)));
        return out;
    }

    private static Map<String, Object> safe(Map<String, Object> m) { return m != null ? m : Map.of(); }

    private static String orDefault(String v, String d) { return v == null || v.isBlank() ? d : v; }
}
