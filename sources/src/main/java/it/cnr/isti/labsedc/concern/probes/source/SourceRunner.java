package it.cnr.isti.labsedc.concern.probes.source;

public interface SourceRunner {
    void start();
    void stop();

    /** True quando la sorgente ha finito da sola (es. replay CSV senza loop). */
    default boolean isFinished() { return false; }
}
