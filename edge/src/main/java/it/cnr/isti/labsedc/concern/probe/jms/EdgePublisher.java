package it.cnr.isti.labsedc.concern.probe.jms;

import it.cnr.isti.labsedc.concern.event.ConcernBaseEvent;
import it.cnr.isti.labsedc.concern.probe.model.EdgeProbeConfig;
import jakarta.jms.Connection;
import jakarta.jms.JMSException;
import jakarta.jms.MessageProducer;
import jakarta.jms.ObjectMessage;
import jakarta.jms.Session;
import jakarta.jms.Topic;
import org.apache.activemq.ActiveMQConnectionFactory;
import org.apache.activemq.ActiveMQSslConnectionFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Arrays;

/**
 * Publisher JMS dell'edge, uno per probe.
 *
 * Ogni messaggio porta gli stessi header del Probe Manager di Concern
 * (concernProbeId, concernProbeType, concernProbeNode): l'Observer del monitor li usa per la
 * vista Flotta senza deserializzare il corpo.
 *
 * L'edge non ha buffer su disco:
 * <ul>
 *   <li>{@link #send} (sorgenti) ritenta con backoff esponenziale 2 s → 60 s finché il broker torna;</li>
 *   <li>{@link #trySend} (ingest HTTP) fa un tentativo e lascia al chiamante la risposta 503.</li>
 * </ul>
 */
public class EdgePublisher {

    public static final String HEADER_PROBE_ID   = "concernProbeId";
    public static final String HEADER_PROBE_TYPE = "concernProbeType";
    public static final String HEADER_PROBE_NODE = "concernProbeNode";

    private static final Logger log = LoggerFactory.getLogger(EdgePublisher.class);

    private static final long INITIAL_BACKOFF_MS = 2_000L;
    private static final long MAX_BACKOFF_MS     = 60_000L;

    private final EdgeProbeConfig.BrokerConfig cfg;
    private final String probeId, probeType, nodeId;

    private Connection      connection;
    private Session         session;
    private MessageProducer producer;
    private long sent;

    /** @param cfg configurazione del broker con i placeholder già risolti. */
    public EdgePublisher(EdgeProbeConfig.BrokerConfig cfg, String probeId, String probeType, String nodeId) {
        this.cfg       = cfg;
        this.probeId   = probeId;
        this.probeType = probeType;
        this.nodeId    = nodeId;
    }

    /** Invia, ritentando con backoff finché riesce o il thread viene interrotto. */
    public void send(ConcernBaseEvent<?> event) {
        long backoff = INITIAL_BACKOFF_MS;
        while (!Thread.currentThread().isInterrupted()) {
            try {
                trySend(event);
                return;
            } catch (JMSException e) {
                log.warn("[{}] broker {} unreachable ({}), retry in {}ms", probeId, cfg.url, e.getMessage(), backoff);
                sleep(backoff);
                backoff = Math.min(backoff * 2, MAX_BACKOFF_MS);
            }
        }
    }

    /** Un tentativo (con una riconnessione se la sessione era scaduta); JMSException se il broker non risponde. */
    public synchronized void trySend(ConcernBaseEvent<?> event) throws JMSException {
        try {
            ensureConnected();
            doSend(event);
        } catch (JMSException first) {
            closeQuietly();
            ensureConnected();
            doSend(event);
        }
    }

    private void ensureConnected() throws JMSException {
        if (session != null && producer != null) return;
        try {
            ActiveMQConnectionFactory factory = cfg.ssl ? buildSslFactory() : buildPlainFactory();
            connection = factory.createConnection(cfg.username, cfg.password);
            session    = connection.createSession(false, Session.AUTO_ACKNOWLEDGE);
            Topic topic = session.createTopic(cfg.topic);
            producer   = session.createProducer(topic);
            connection.start();
            log.info("[{}] connected to broker {} topic {}", probeId, cfg.url, cfg.topic);
        } catch (JMSException e) {
            closeQuietly();
            throw e;
        } catch (RuntimeException e) {
            closeQuietly();
            JMSException j = new JMSException("broker connection failed: " + e.getMessage());
            j.initCause(e);
            throw j;
        }
    }

    private void doSend(ConcernBaseEvent<?> event) throws JMSException {
        ObjectMessage msg = session.createObjectMessage();
        msg.setObject(event);
        msg.setStringProperty(HEADER_PROBE_ID, probeId);
        if (probeType != null) msg.setStringProperty(HEADER_PROBE_TYPE, probeType);
        if (nodeId    != null) msg.setStringProperty(HEADER_PROBE_NODE, nodeId);
        producer.send(msg);
        if (++sent % 100 == 1) log.info("[{}] {} events sent to {}", probeId, sent, cfg.topic);
    }

    private ActiveMQConnectionFactory buildPlainFactory() {
        ActiveMQConnectionFactory f = new ActiveMQConnectionFactory(cfg.url);
        f.setTrustAllPackages(false);
        f.setTrustedPackages(new ArrayList<>(Arrays.asList(resolvedPackages().split(","))));
        return f;
    }

    private ActiveMQConnectionFactory buildSslFactory() throws JMSException {
        try {
            ActiveMQSslConnectionFactory f = new ActiveMQSslConnectionFactory(cfg.url);
            if (cfg.keyStore           != null) f.setKeyStore(cfg.keyStore);
            if (cfg.keyStorePassword   != null) f.setKeyStorePassword(cfg.keyStorePassword);
            if (cfg.trustStore         != null) f.setTrustStore(cfg.trustStore);
            if (cfg.trustStorePassword != null) f.setTrustStorePassword(cfg.trustStorePassword);
            f.setTrustAllPackages(false);
            f.setTrustedPackages(new ArrayList<>(Arrays.asList(resolvedPackages().split(","))));
            return f;
        } catch (Exception e) {
            throw new JMSException("SSL factory init failed: " + e.getMessage());
        }
    }

    private String resolvedPackages() {
        return cfg.trustedPackages != null ? cfg.trustedPackages
                : "it.cnr.isti.labsedc.concern,java.lang,java.util,javax.security";
    }

    public synchronized void close() { closeQuietly(); }

    private void closeQuietly() {
        try { if (producer   != null) producer.close();   } catch (Exception ignored) { }
        try { if (session    != null) session.close();    } catch (Exception ignored) { }
        try { if (connection != null) connection.close(); } catch (Exception ignored) { }
        producer = null; session = null; connection = null;
    }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
