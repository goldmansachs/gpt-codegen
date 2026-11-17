package org.rj.modelgen.bpmn.intrep.model.snapshot;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.Objects;

@JsonIgnoreProperties(ignoreUnknown = true)
public class InputValue {
    private String key;
    private String canonical;
    private String raw;
    private String variableSource;

    public InputValue() {
    }

    public InputValue(String key, String canonical, String raw) {
        this.key = key;
        this.canonical = canonical;
        this.raw = raw;
    }

    public InputValue(String key, String canonical, String raw, String variableSource) {
        this(key, canonical, raw);
        this.variableSource = variableSource;
    }

    public String getVariableSource() {
        return variableSource;
    }

    public void setVariableSource(String variableSource) {
        this.variableSource = variableSource;
    }

    @JsonIgnore
    public boolean matchesVariableSource(String current) {
        // Older serialized snapshots do not carry a source kind.
        return variableSource == null || Objects.equals(variableSource, current);
    }

    public String getKey() {
        return key;
    }

    public void setKey(String key) {
        this.key = key;
    }

    public String getCanonical() {
        return canonical;
    }

    public void setCanonical(String canonical) {
        this.canonical = canonical;
    }

    public String getRaw() {
        return raw;
    }

    public void setRaw(String raw) {
        this.raw = raw;
    }
}
