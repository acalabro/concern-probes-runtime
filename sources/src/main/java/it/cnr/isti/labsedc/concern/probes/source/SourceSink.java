package it.cnr.isti.labsedc.concern.probes.source;

import java.util.Map;

/**
 * Destinazione dei payload prodotti da una sorgente: la probe del monitor, la probe del runtime
 * edge o il raccoglitore dell'anteprima. Non dipende da classi del monitor né dell'edge.
 */
public interface SourceSink {

    /** Un payload letto dalla sorgente; sourceLabel finisce in property.source. */
    void accept(Map<String, Object> payload, String sourceLabel);

    /** Id della probe, per i log. */
    String probeId();

    /** Log della probe (errori della sorgente, fine di un replay, …). */
    SourceLog log();
}
