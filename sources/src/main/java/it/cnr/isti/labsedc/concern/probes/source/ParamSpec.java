package it.cnr.isti.labsedc.concern.probes.source;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * Descrizione di un parametro (di una sorgente o di un template), da cui la UI genera il form.
 * Tipi: string, integer, number, boolean, path, url, secret, map, enum.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ParamSpec {
    public String  name;
    public String  type = "string";
    public String  label;
    public boolean required;
    /** Valore predefinito, già nel tipo giusto (numero, booleano, stringa). */
    @JsonAlias("default")
    public Object  defaultValue;
    public Double  min;
    public Double  max;
    public String  unit;
    public String  description;
    /** Valori ammessi per il tipo enum. */
    public List<String> options;

    public ParamSpec() { }

    public static ParamSpec of(String name, String type, Object def, String description) {
        ParamSpec p = new ParamSpec();
        p.name = name;
        p.type = type;
        p.defaultValue = def;
        p.description = description;
        return p;
    }

    public ParamSpec required()           { this.required = true; return this; }
    public ParamSpec min(double v)        { this.min = v; return this; }
    public ParamSpec max(double v)        { this.max = v; return this; }
    public ParamSpec unit(String u)       { this.unit = u; return this; }
    public ParamSpec label(String l)      { this.label = l; return this; }
    public ParamSpec options(String... o) { this.options = List.of(o); this.type = "enum"; return this; }
}
