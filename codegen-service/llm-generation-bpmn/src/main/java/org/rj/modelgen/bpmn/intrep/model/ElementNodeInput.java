package org.rj.modelgen.bpmn.intrep.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import org.rj.modelgen.bpmn.component.common.BpmnComponentInputSourceType;

import java.util.List;
import java.util.Optional;

import static org.rj.modelgen.bpmn.component.common.BpmnComponentInputSourceType.*;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.Patterns.*;

@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonPropertyOrder({ "name", "value", "variableSource", "isProvided", "properties" })
public class ElementNodeInput {
    private String name;
    private String value;
    private String variableSource;
    private List<ElementNodeInput> properties;
    private Boolean isProvided;
    @JsonIgnore
    private transient String rawValue;
    @JsonIgnore
    private transient boolean rawPassthrough;

    public ElementNodeInput() {
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getValue() {
        return value;
    }

    public void setValue(String value) {
        this.value = value;
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public String getVariableSource() {
        return variableSource;
    }

    public void setVariableSource(String variableSource) {
        this.variableSource = variableSource;
    }

    public List<ElementNodeInput> getProperties() {
        return properties;
    }

    public void setProperties(List<ElementNodeInput> properties) {
        this.properties = properties;
    }

    public Boolean getIsProvided() {
        return isProvided;
    }

    public void setIsProvided(Boolean isProvided) {
        this.isProvided = isProvided;
    }

    /** The value as read from the BPMN source, before conversion to canonical syntax; null if never converted. */
    @JsonIgnore
    public String getRawValue() {
        return rawValue;
    }

    @JsonIgnore
    public void setRawValue(String rawValue) {
        this.rawValue = rawValue;
    }

    /** The source value could not be parsed and was kept unconverted. */
    @JsonIgnore
    public boolean isRawPassthrough() {
        return rawPassthrough;
    }

    @JsonIgnore
    public void setRawPassthrough(boolean rawPassthrough) {
        this.rawPassthrough = rawPassthrough;
    }

    @JsonIgnore
    public Boolean hasProperties() {
        return properties != null && !properties.isEmpty();
    }

    @JsonIgnore
    public Optional<ElementNodeInput> findProperty(String name) {
        if (properties == null || name == null) {
            return Optional.empty();
        }
        return properties.stream()
                .filter(prop -> prop.getName().equals(name))
                .findFirst();
    }

    @JsonIgnore
    public String findPropertyValueOrDefault(String name, String defaultValue) {
        if (properties == null || name == null) {
            return defaultValue;
        }
        return properties.stream()
                .filter(prop -> prop.getName().equals(name))
                .findFirst()
                .map(ElementNodeInput::getValue)
                .orElse(defaultValue);
    }

    @JsonIgnore
    public List<ElementNodeInput> findAllProperties(String name) {
        if (properties == null || name == null) {
            return List.of();
        }
        return properties.stream()
                .filter(prop -> prop.getName().equals(name))
                .toList();
    }

    @JsonIgnore
    public static ElementNodeInput createInputFromAttribute(String attrInputName, String value, boolean isProvided) {
        ElementNodeInput input = new ElementNodeInput();
        input.setName(attrInputName);
        input.setValue(value);
        input.setVariableSource(getVariableSourceType(value).toString());
        input.setIsProvided(isProvided);
        return input;
    }

    @JsonIgnore
    public static ElementNodeInput createConstant(String name, String value) {
        ElementNodeInput input = new ElementNodeInput();
        input.setName(name);
        input.setVariableSource(CONSTANT.toString());
        input.setValue(value);
        input.setIsProvided(true);
        return input;
    }

    @JsonIgnore
    public static ElementNodeInput createExpression(String name, String value) {
        ElementNodeInput input = new ElementNodeInput();
        input.setName(name);
        input.setVariableSource(EXPRESSION.toString());
        input.setValue(value);
        input.setIsProvided(true);
        return input;
    }

    @JsonIgnore
    public static ElementNodeInput createScript(String name, String value) {
        ElementNodeInput input = new ElementNodeInput();
        input.setName(name);
        input.setVariableSource(SCRIPT.toString());
        input.setValue(value);
        input.setIsProvided(true);
        return input;
    }


    /**
     * EXPRESSION: Single-line with only getVariable [RO]
     * SCRIPT: Multi-line or contains getVariable & setVariable [RW]
     * CONSTANT: a constant, no read/write action
     */
    private static BpmnComponentInputSourceType getVariableSourceType(String value) {
        if (value == null || value.trim().isEmpty()) {
            return CONSTANT;
        }

        if (value.contains("\n") || VAR_PAYLOAD_WRITE_PATTERN.matcher(value).find() || VAR_WRITE_PATTERN.matcher(value).find()) {
            return SCRIPT;
        }

        String trimmed = value.trim();
        if (trimmed.startsWith("return ") || trimmed.startsWith("return;") || THROW_ERROR_PATTERN.matcher(value).find()) {
            return SCRIPT;
        }

        if (VAR_PAYLOAD_READ_PATTERN.matcher(value).find()
                || VAR_INTERPOLATED_PAYLOAD_READ_PATTERN.matcher(value).find()
                || GLOBAL_VAR_READ_PATTERN.matcher(value).find()
                || trimmed.contains("${")
                || (trimmed.startsWith("${") && trimmed.endsWith("}"))) {
            return EXPRESSION;
        }

        return CONSTANT;
    }
}
