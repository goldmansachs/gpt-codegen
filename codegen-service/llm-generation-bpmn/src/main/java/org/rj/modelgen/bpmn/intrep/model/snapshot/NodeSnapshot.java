package org.rj.modelgen.bpmn.intrep.model.snapshot;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import org.rj.modelgen.bpmn.intrep.model.ElementNodeInput;
import org.rj.modelgen.bpmn.intrep.model.IterationConfig;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

@JsonIgnoreProperties(ignoreUnknown = true)
public class NodeSnapshot {
    private String elementType;
    private String description;
    private IterationConfig iterationConfig;
    private List<InputValue> inputs = new ArrayList<>();
    private String elementXml;
    // Outgoing sequence flow ids per target, in source order - a list since two branches (e.g. gateway conditions) can share a target.
    private Map<String, List<String>> sequenceFlowIds = new LinkedHashMap<>();

    public String getElementType() {
        return elementType;
    }

    public void setElementType(String elementType) {
        this.elementType = elementType;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public IterationConfig getIterationConfig() {
        return iterationConfig;
    }

    public void setIterationConfig(IterationConfig iterationConfig) {
        this.iterationConfig = iterationConfig;
    }

    public List<InputValue> getInputs() {
        return inputs;
    }

    public void setInputs(List<InputValue> inputs) {
        this.inputs = inputs;
    }

    public Map<String, List<String>> getSequenceFlowIds() {
        return sequenceFlowIds;
    }

    public void setSequenceFlowIds(Map<String, List<String>> sequenceFlowIds) {
        this.sequenceFlowIds = sequenceFlowIds == null ? new LinkedHashMap<>() : sequenceFlowIds;
    }

    /** The source element with its attributes and non-flow children; flow nodes nested in it are dropped. */
    public String getElementXml() {
        return elementXml;
    }

    public void setElementXml(String elementXml) {
        this.elementXml = elementXml;
    }

    // Unedited inputs may already be resolved in place to their raw form, so each leaf matches its recorded (canonical, raw) pair rather than serialized equality.
    @JsonIgnore
    public boolean matchesInputs(List<ElementNodeInput> currentInputs, String stableIdName) {
        List<Map.Entry<String, ElementNodeInput>> current = new ArrayList<>();
        flattenInputs(currentInputs, InputKeys.ROOT, stableIdName, current);
        if (current.size() != inputs.size()) return false;
        for (var entry : current) {
            boolean matches = inputs.stream().anyMatch(recorded -> entry.getKey().equals(recorded.getKey())
                    && recorded.matchesVariableSource(entry.getValue().getVariableSource())
                    && (entry.getValue().getValue().equals(recorded.getCanonical()) || entry.getValue().getValue().equals(recorded.getRaw())));
            if (!matches) return false;
        }
        return true;
    }

    @JsonIgnore
    public boolean matchesInput(String key, String value) {
        return value != null && inputs.stream().anyMatch(recorded -> Objects.equals(key, recorded.getKey())
                && (value.equals(recorded.getCanonical()) || value.equals(recorded.getRaw())));
    }

    // Must mirror ReverseRenderSnapshotRecorder's flattening so keys match the recorded ones.
    private static void flattenInputs(List<ElementNodeInput> inputs, String parentKey, String stableIdName, List<Map.Entry<String, ElementNodeInput>> out) {
        if (inputs == null) return;
        List<String> keys = InputKeys.keysFor(inputs, parentKey, stableIdName);
        for (int i = 0; i < inputs.size(); i++) {
            ElementNodeInput input = inputs.get(i);
            if (input.hasProperties()) {
                flattenInputs(input.getProperties(), keys.get(i), stableIdName, out);
            } else if (input.getValue() != null) {
                out.add(Map.entry(keys.get(i), input));
            }
        }
    }

    /** Names of the top-level inputs the source node had when it was reverse rendered. */
    @JsonIgnore
    public Set<String> inputNames() {
        return inputs.stream().map(i -> InputKeys.rootName(i.getKey())).collect(Collectors.toSet());
    }

    @JsonIgnore
    public Optional<InputValue> findInput(String key, String canonical) {
        return findInput(key, canonical, input -> true);
    }

    @JsonIgnore
    public Optional<InputValue> findInput(String key, String canonical, String variableSource) {
        return findInput(key, canonical, input -> input.matchesVariableSource(variableSource));
    }

    private Optional<InputValue> findInput(String key, String canonical, Predicate<InputValue> sourceMatches) {
        var byKey = inputs.stream().filter(sourceMatches)
                .filter(i -> Objects.equals(i.getKey(), key) && Objects.equals(i.getCanonical(), canonical))
                .findFirst();
        if (byKey.isPresent()) return byKey;

        // Array entries without a stable id can be reordered; fall back to an unambiguous value match
        var byValue = inputs.stream().filter(sourceMatches)
                .filter(i -> Objects.equals(i.getCanonical(), canonical) && sameInputName(i.getKey(), key))
                .toList();
        if (byValue.isEmpty()) return Optional.empty();
        long distinctRaw = byValue.stream().map(InputValue::getRaw).distinct().count();
        return distinctRaw == 1 ? Optional.of(byValue.get(0)) : Optional.empty();
    }

    private static boolean sameInputName(String a, String b) {
        return a != null && b != null && lastSegmentName(a).equals(lastSegmentName(b));
    }

    private static String lastSegmentName(String key) {
        String last = key.substring(key.lastIndexOf('.') + 1);
        int end = last.length();
        int bracket = last.indexOf('[');
        int hash = last.indexOf('#');
        if (bracket >= 0) end = bracket;
        if (hash >= 0 && hash < end) end = hash;
        return last.substring(0, end);
    }
}
