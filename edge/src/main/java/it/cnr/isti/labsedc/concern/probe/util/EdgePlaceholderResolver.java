package it.cnr.isti.labsedc.concern.probe.util;

import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Risolve i placeholder ${...} delle definizioni di probe, come PlaceholderResolver del
 * Probe Manager: ${uuid}, ${now}, ${env.X}, ${sys.x}, ${payload}, ${payload.a.b} e le variabili
 * di contesto ${probe.id} e ${node}.
 */
public class EdgePlaceholderResolver {

    private static final Pattern PH = Pattern.compile("\\$\\{([^}]+)\\}");

    private final Map<String, Object> payload;
    private final Map<String, String> vars;

    public EdgePlaceholderResolver(Map<String, Object> payload) {
        this(payload, Map.of());
    }

    public EdgePlaceholderResolver(Map<String, Object> payload, Map<String, String> vars) {
        this.payload = payload != null ? payload : Map.of();
        this.vars    = vars    != null ? vars    : Map.of();
    }

    /** I placeholder sconosciuti restano come sono. */
    public String resolve(String template) { return resolve(template, false); }

    /** null se almeno un placeholder non si risolve. */
    public String resolveOrNull(String template) { return resolve(template, true); }

    private String resolve(String template, boolean strict) {
        if (template == null) return null;
        Matcher m = PH.matcher(template);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String val = resolveExpr(m.group(1).trim());
            if (val == null && strict) return null;
            m.appendReplacement(sb, Matcher.quoteReplacement(val != null ? val : m.group(0)));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private String resolveExpr(String expr) {
        switch (expr) {
            case "uuid":    return UUID.randomUUID().toString();
            case "now":     return String.valueOf(System.currentTimeMillis());
            case "payload": return payload.toString();
            default:
                if (expr.startsWith("env."))     return System.getenv(expr.substring(4));
                if (expr.startsWith("sys."))     return System.getProperty(expr.substring(4));
                if (expr.startsWith("payload.")) return lookupPath(payload, expr.substring(8));
                return vars.get(expr);
        }
    }

    @SuppressWarnings("unchecked")
    private static String lookupPath(Map<String, Object> root, String path) {
        Object cur = root;
        for (String p : path.split("\\.")) {
            if (cur instanceof Map<?, ?> mp) cur = ((Map<String, Object>) mp).get(p);
            else return null;
            if (cur == null) return null;
        }
        return String.valueOf(cur);
    }
}
