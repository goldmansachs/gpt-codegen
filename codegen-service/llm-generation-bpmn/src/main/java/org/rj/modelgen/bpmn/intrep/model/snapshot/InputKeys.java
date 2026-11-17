package org.rj.modelgen.bpmn.intrep.model.snapshot;

import org.rj.modelgen.bpmn.intrep.model.ElementNodeInput;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

// Stable keys for matching an input across an LLM round trip with its reverse-rendered value: name, name[stableId] when identified, else name#n.
public final class InputKeys {

    public static final String ROOT = "";

    private InputKeys() {
    }

    public static List<String> keysFor(List<ElementNodeInput> inputs, String parentKey, String stableIdName) {
        List<String> keys = new ArrayList<>(inputs.size());
        Map<String, Integer> occurrences = new HashMap<>();
        for (ElementNodeInput input : inputs) {
            String name = String.valueOf(input.getName());
            String stableId = stableIdName != null && input.hasProperties() ? input.findPropertyValueOrDefault(stableIdName, null) : null;
            String segment;
            if (stableId != null) {
                segment = name + "[" + stableId + "]";
            } else {
                int occurrence = occurrences.merge(name, 1, Integer::sum);
                segment = occurrence == 1 ? name : name + "#" + occurrence;
            }
            keys.add(parentKey.isEmpty() ? segment : parentKey + "." + segment);
        }
        return keys;
    }

    // The input name a key belongs to, without its path, stable id or occurrence suffix.
    public static String rootName(String key) {
        for (int i = 0; i < key.length(); i++) {
            char c = key.charAt(i);
            if (c == '.' || c == '[' || c == '#') return key.substring(0, i);
        }
        return key;
    }
}
