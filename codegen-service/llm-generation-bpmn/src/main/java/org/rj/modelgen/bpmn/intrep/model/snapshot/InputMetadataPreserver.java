package org.rj.modelgen.bpmn.intrep.model.snapshot;

import org.rj.modelgen.bpmn.component.BpmnComponentLibrary;
import org.rj.modelgen.bpmn.intrep.model.ElementNodeInput;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

public final class InputMetadataPreserver {
    private InputMetadataPreserver() {}

    public static void restore(List<ElementNodeInput> source, List<ElementNodeInput> edited,
                               BpmnComponentLibrary library, String stableIdName) {
        if (source == null || edited == null) return;
        Set<ElementNodeInput> used = Collections.newSetFromMap(new IdentityHashMap<>());
        Set<ElementNodeInput> matched = Collections.newSetFromMap(new IdentityHashMap<>());
        for (ElementNodeInput current : edited) {
            List<ElementNodeInput> candidates = named(source, current.getName());
            String id = stableIdName == null ? null : current.findProperty(stableIdName).map(ElementNodeInput::getValue)
                    .filter(value -> !value.isBlank()).orElse(null);
            if (id != null) {
                matchIdentity(current, candidates, used, matched, s -> id.equals(s.findPropertyValueOrDefault(stableIdName, null)), library, stableIdName);
                if (!matched.contains(current)) discardEntry(current, library, stableIdName);
                matched.add(current); // An explicit new identity must not inherit an old instance's metadata.
                continue;
            }
        }
        for (ElementNodeInput current : edited) {
            if (matched.contains(current)) continue;
            List<ElementNodeInput> candidates = named(source, current.getName());
            List<String> keys = library.getInputIdentityProperties(current.getName());
            for (String key : keys) {
                String value = current.findPropertyValueOrDefault(key, null);
                if (value == null || candidates.stream().noneMatch(s -> s.findPropertyValueOrDefault(key, null) != null)) continue;
                long currentOccurrences = named(edited, current.getName()).stream()
                        .filter(e -> value.equals(e.findPropertyValueOrDefault(key, null))).count();
                List<ElementNodeInput> identified = candidates.stream()
                        .filter(s -> value.equals(s.findPropertyValueOrDefault(key, null))).toList();
                if (currentOccurrences != 1 || identified.size() > 1) continue;
                if (identified.size() == 1 && !used.contains(identified.get(0))) {
                    match(current, identified, used, matched, s -> true, library, stableIdName);
                }
                if (!matched.contains(current)) discardEntry(current, library, stableIdName);
                matched.add(current);
                break;
            }
        }
        for (ElementNodeInput current : edited) {
            if (!matched.contains(current)) match(current, named(source, current.getName()), used, matched,
                    s -> sameSemantics(s, current, library), library, stableIdName);
        }
        for (ElementNodeInput current : edited) {
            if (matched.contains(current)) continue;
            List<ElementNodeInput> remainingSource = named(source, current.getName()).stream().filter(s -> !used.contains(s)).toList();
            long remainingEdited = named(edited, current.getName()).stream().filter(e -> !matched.contains(e)).count();
            if (remainingSource.size() == 1 && remainingEdited == 1) {
                restoreEntry(remainingSource.get(0), current, library, stableIdName);
                used.add(remainingSource.get(0));
                matched.add(current);
            } else if (!remainingSource.isEmpty() && hasMetadata(remainingSource, library)) {
                throw new IllegalStateException("Cannot preserve source identity for ambiguous repeated input '"
                        + current.getName() + "'; retain its stable identity in the edit response");
            } else {
                discardEntry(current, library, null);
            }
        }
    }

    public static void discard(List<ElementNodeInput> inputs, BpmnComponentLibrary library) {
        if (inputs != null) inputs.forEach(input -> discardEntry(input, library, null));
    }

    private static void discardEntry(ElementNodeInput input, BpmnComponentLibrary library, String retainedId) {
        if (!input.hasProperties()) return;
        Set<String> metadata = library.getInputPreservationProperties(input.getName());
        List<ElementNodeInput> properties = new ArrayList<>(input.getProperties().stream()
                .filter(p -> !metadata.contains(p.getName()) || Objects.equals(retainedId, p.getName())).toList());
        input.setProperties(properties);
        discard(properties, library);
    }

    private static List<ElementNodeInput> named(List<ElementNodeInput> inputs, String name) {
        return inputs.stream().filter(input -> Objects.equals(name, input.getName())).toList();
    }

    private static void match(ElementNodeInput current, List<ElementNodeInput> candidates, Set<ElementNodeInput> used,
                              Set<ElementNodeInput> matched, Predicate<ElementNodeInput> predicate,
                              BpmnComponentLibrary library, String stableIdName) {
        List<ElementNodeInput> matches = candidates.stream().filter(s -> !used.contains(s)).filter(predicate).toList();
        if (matches.size() != 1) return;
        ElementNodeInput original = matches.get(0);
        restoreEntry(original, current, library, stableIdName);
        used.add(original);
        matched.add(current);
    }

    private static void matchIdentity(ElementNodeInput current, List<ElementNodeInput> candidates, Set<ElementNodeInput> used,
                                      Set<ElementNodeInput> matched, Predicate<ElementNodeInput> predicate,
                                      BpmnComponentLibrary library, String stableIdName) {
        List<ElementNodeInput> identified = candidates.stream().filter(predicate).toList();
        if (identified.size() > 1 || identified.stream().anyMatch(used::contains)) {
            throw new IllegalStateException("Repeated input '" + current.getName() + "' reuses an ambiguous source identity");
        }
        match(current, candidates, used, matched, predicate, library, stableIdName);
    }

    private static void restoreEntry(ElementNodeInput source, ElementNodeInput current,
                                     BpmnComponentLibrary library, String stableIdName) {
        if (!current.hasProperties()) return;
        if (!source.hasProperties()) {
            discardEntry(current, library, null);
            return;
        }
        Set<String> metadata = library.getInputPreservationProperties(current.getName());
        Set<String> retained = library.getInputPreservationProperties(source, current);
        List<ElementNodeInput> properties = new ArrayList<>();
        current.getProperties().stream().filter(p -> !metadata.contains(p.getName())).forEach(properties::add);
        source.getProperties().stream().filter(p -> retained.contains(p.getName()))
                .forEach(p -> properties.add(ElementNodeInput.createConstant(p.getName(), p.getValue())));
        current.setProperties(properties);
        restore(source.getProperties().stream().filter(p -> !metadata.contains(p.getName())).toList(),
                properties.stream().filter(p -> !metadata.contains(p.getName())).toList(), library, stableIdName);
    }

    private static boolean hasMetadata(List<ElementNodeInput> inputs, BpmnComponentLibrary library) {
        return inputs.stream().filter(ElementNodeInput::hasProperties)
                .anyMatch(input -> input.getProperties().stream()
                        .anyMatch(p -> library.getInputPreservationProperties(input.getName()).contains(p.getName()))
                        || hasMetadata(input.getProperties(), library));
    }

    private static boolean sameSemantics(ElementNodeInput source, ElementNodeInput current, BpmnComponentLibrary library) {
        if (!Objects.equals(source.getName(), current.getName()) || !Objects.equals(source.getValue(), current.getValue())
                || !Objects.equals(source.getVariableSource(), current.getVariableSource())) return false;
        Set<String> metadata = library.getInputPreservationProperties(current.getName());
        List<ElementNodeInput> a = semanticProperties(source, metadata);
        List<ElementNodeInput> b = semanticProperties(current, metadata);
        if (a.size() != b.size()) return false;
        List<ElementNodeInput> unmatched = new ArrayList<>(a);
        for (ElementNodeInput property : b) {
            ElementNodeInput match = unmatched.stream().filter(p -> sameSemantics(p, property, library)).findFirst().orElse(null);
            if (match == null) return false;
            unmatched.remove(match);
        }
        return true;
    }

    private static List<ElementNodeInput> semanticProperties(ElementNodeInput input, Set<String> metadata) {
        return input.getProperties() == null ? List.of()
                : input.getProperties().stream().filter(p -> !metadata.contains(p.getName())).toList();
    }
}
