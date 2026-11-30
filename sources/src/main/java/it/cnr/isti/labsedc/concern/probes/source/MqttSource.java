package it.cnr.isti.labsedc.concern.probes.source;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken;
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended;
import org.eclipse.paho.client.mqttv3.MqttClient;
import org.eclipse.paho.client.mqttv3.MqttConnectOptions;
import org.eclipse.paho.client.mqttv3.MqttMessage;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Bridge MQTT → Concern: si sottoscrive a un topic e trasforma ogni messaggio in un evento.
 * Un payload JSON oggetto diventa property.payload; altrimenti {@code {"value": ...}}.
 * Aggiunge sempre {@code mqttTopic}. Si riconnette da solo (Paho automaticReconnect).
 */
public class MqttSource implements SourceAdapter {

    public static final String TYPE = "mqtt";
    private static final ObjectMapper JSON = new ObjectMapper();

    @Override public String type() { return TYPE; }

    @Override public String description() { return "Subscribes to an MQTT topic and turns each message into an event"; }

    @Override public List<ParamSpec> params() {
        return List.of(
                ParamSpec.of("brokerUrl", "url", null, "MQTT broker, e.g. tcp://broker:1883 or ssl://broker:8883").required().label("Broker URL"),
                ParamSpec.of("topic", "string", null, "Topic filter, wildcards allowed (sensors/+/temp)").required().label("Topic"),
                ParamSpec.of("qos", "enum", "0", "Subscription QoS").options("0", "1", "2").label("QoS"),
                ParamSpec.of("username", "string", null, "Optional user name").label("User"),
                ParamSpec.of("password", "secret", null, "Optional password; prefer ${env.MQTT_PASSWORD}").label("Password"),
                ParamSpec.of("clientId", "string", null, "Client id (default: concern-<probe>-<random>)").label("Client id"));
    }

    @Override
    public SourceRunner create(SourceSink sink, Map<String, Object> p) {
        String url   = Params.required(p, "brokerUrl", TYPE);
        String topic = Params.required(p, "topic", TYPE);
        int qos      = (int) Params.num(p, "qos", 0);
        if (qos < 0 || qos > 2) throw new IllegalArgumentException(TYPE + ": 'qos' must be 0, 1 or 2");
        if (!url.matches("(tcp|ssl|ws|wss)://.+")) throw new IllegalArgumentException(TYPE + ": 'brokerUrl' must start with tcp://, ssl://, ws:// or wss://");
        String clientId = Params.str(p, "clientId", null);
        if (clientId == null || clientId.isBlank())
            clientId = "concern-" + sink.probeId() + "-" + UUID.randomUUID().toString().substring(0, 6);
        return new Runner(sink, url, topic, qos, Params.str(p, "username", null), Params.str(p, "password", null), clientId);
    }

    static Map<String, Object> toPayload(String topic, byte[] bytes) {
        String text = new String(bytes, StandardCharsets.UTF_8);
        Map<String, Object> m = new LinkedHashMap<>();
        try {
            JsonNode n = JSON.readTree(text);
            if (n != null && n.isObject()) m.putAll(JSON.convertValue(n, new TypeReference<LinkedHashMap<String, Object>>() { }));
            else if (n != null && !n.isMissingNode()) m.put("value", JSON.convertValue(n, Object.class));
            else m.put("value", text);
        } catch (Exception e) {
            m.put("value", text);
        }
        m.put("mqttTopic", topic);
        return m;
    }

    private static final class Runner implements SourceRunner, MqttCallbackExtended {
        private static final Logger log = LoggerFactory.getLogger(Runner.class);
        private final SourceSink sink;
        private final String url, topic, username, password, clientId;
        private final int qos;
        private MqttClient client;

        Runner(SourceSink sink, String url, String topic, int qos, String username, String password, String clientId) {
            this.sink = sink; this.url = url; this.topic = topic; this.qos = qos;
            this.username = username; this.password = password; this.clientId = clientId;
        }

        @Override public void start() {
            try {
                client = new MqttClient(url, clientId, new MemoryPersistence());
                client.setCallback(this);
                MqttConnectOptions o = new MqttConnectOptions();
                o.setAutomaticReconnect(true);
                o.setCleanSession(true);
                o.setConnectionTimeout(10);
                if (username != null && !username.isBlank()) o.setUserName(username);
                if (password != null && !password.isBlank()) o.setPassword(password.toCharArray());
                client.connect(o);
                client.subscribe(topic, qos);
                log.info("[{}] mqtt subscribed to {} on {}", sink.probeId(), topic, url);
            } catch (Exception e) {
                throw new IllegalStateException("mqtt connection to " + url + " failed: " + e.getMessage(), e);
            }
        }

        @Override public void connectComplete(boolean reconnect, String serverURI) {
            if (!reconnect) return;
            try { client.subscribe(topic, qos); sink.log().info("mqtt reconnected to " + serverURI); }
            catch (Exception e) { sink.log().warn("mqtt resubscribe failed: " + e.getMessage()); }
        }

        @Override public void connectionLost(Throwable cause) {
            sink.log().warn("mqtt connection lost: " + (cause != null ? cause.getMessage() : "unknown") + " (reconnecting)");
        }

        @Override public void messageArrived(String t, MqttMessage message) {
            try { sink.accept(toPayload(t, message.getPayload()), TYPE); }
            catch (Throwable e) { log.warn("mqtt message: {}", e.getMessage()); }
        }

        @Override public void deliveryComplete(IMqttDeliveryToken token) { }

        @Override public void stop() {
            try { if (client != null && client.isConnected()) client.disconnect(1000); } catch (Exception ignored) { }
            try { if (client != null) client.close(); } catch (Exception ignored) { }
        }
    }
}
