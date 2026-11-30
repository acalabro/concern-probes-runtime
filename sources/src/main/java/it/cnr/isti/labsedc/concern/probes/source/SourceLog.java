package it.cnr.isti.labsedc.concern.probes.source;

/** Log di una probe visibile all'utente (nel monitor: ring buffer per probe; sull'edge: slf4j). */
public interface SourceLog {
    void info(String message);
    void warn(String message);
    void error(String message);
}
