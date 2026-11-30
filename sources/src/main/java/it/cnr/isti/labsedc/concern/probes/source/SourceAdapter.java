package it.cnr.isti.labsedc.concern.probes.source;

import java.util.List;
import java.util.Map;

/**
 * SPI delle sorgenti attive, comune al Probe Manager del monitor e al runtime edge
 * (modulo concern-probe-sources). Gli adapter di serie sono registrati da {@link SourceRegistry};
 * altri si aggiungono con un file META-INF/services/it.cnr.isti.labsedc.concern.probes.source.SourceAdapter.
 */
public interface SourceAdapter {

    String type();

    /** Crea un runner che consegna i payload al sink; lancia IllegalArgumentException se i parametri non vanno. */
    SourceRunner create(SourceSink sink, Map<String, Object> params);

    /** Descrizione breve, mostrata nel wizard. */
    default String description() { return type(); }

    /** Schema dei parametri, per il form del wizard. */
    default List<ParamSpec> params() { return List.of(); }

    /**
     * True se il runtime edge (concern-probe-edge.jar) sa eseguire questa sorgente. Dalla 0.3.0
     * monitor ed edge condividono questo modulo, quindi vale per tutti gli adapter di serie;
     * un adapter aggiunto solo al monitor può restituire false.
     */
    default boolean edgeSupported() { return true; }
}
