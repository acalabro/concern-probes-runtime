package it.cnr.isti.labsedc.concern.probes.source;

import java.util.Map;

/**
 * Lettura tollerante dei parametri delle sorgenti: accetta sia i tipi YAML/JSON nativi sia le
 * stringhe (come quelle prodotte dai placeholder dei template).
 */
final class Params {

    private Params() { }

    static String str(Map<String, Object> p, String k, String d) {
        Object o = p.get(k);
        return o == null ? d : o.toString();
    }

    static String required(Map<String, Object> p, String k, String type) {
        String v = str(p, k, null);
        if (v == null || v.isBlank()) throw new IllegalArgumentException(type + ": '" + k + "' required");
        return v;
    }

    static long num(Map<String, Object> p, String k, long d) {
        Object o = p.get(k);
        if (o instanceof Number n) return n.longValue();
        if (o instanceof String s && !s.isBlank()) {
            try { return (long) Double.parseDouble(s.trim()); }
            catch (NumberFormatException e) { throw new IllegalArgumentException("'" + k + "' must be a number: " + s); }
        }
        return d;
    }

    static double dbl(Map<String, Object> p, String k, double d) {
        Object o = p.get(k);
        if (o instanceof Number n) return n.doubleValue();
        if (o instanceof String s && !s.isBlank()) {
            try { return Double.parseDouble(s.trim()); }
            catch (NumberFormatException e) { throw new IllegalArgumentException("'" + k + "' must be a number: " + s); }
        }
        return d;
    }

    static boolean bool(Map<String, Object> p, String k, boolean d) {
        Object o = p.get(k);
        if (o instanceof Boolean b) return b;
        if (o instanceof String s && !s.isBlank()) return Boolean.parseBoolean(s.trim());
        return d;
    }

    @SuppressWarnings("unchecked")
    static Map<String, String> map(Map<String, Object> p, String k) {
        Object o = p.get(k);
        if (o == null) return Map.of();
        if (!(o instanceof Map)) throw new IllegalArgumentException("'" + k + "' must be a map");
        Map<String, String> out = new java.util.LinkedHashMap<>();
        ((Map<Object, Object>) o).forEach((a, b) -> out.put(String.valueOf(a), String.valueOf(b)));
        return out;
    }
}
