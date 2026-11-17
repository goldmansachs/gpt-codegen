package org.rj.modelgen.bpmn.intrep.model.snapshot;

import org.rj.modelgen.bpmn.component.BpmnComponent;
import org.rj.modelgen.bpmn.component.common.BpmnComponentVariableType;

import java.util.*;
import java.util.function.Predicate;

import static org.rj.modelgen.bpmn.generation.BpmnConstants.CommonTaskConstants.RETRY_CYCLE_ELEMENT;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.CommonTaskConstants.RETRY_CYCLE_INPUT;

// XML attribute/element names owned by a component's declared inputs, per nesting level; anything else is carried over from source.
public final class ManagedXml {

    private final Set<String> attributes = new HashSet<>();
    private final Set<String> elements = new HashSet<>();
    private final Map<String, ManagedXml> nested = new HashMap<>();

    public static ManagedXml of(BpmnComponent component, Collection<String> extraElements) {
        return of(component, extraElements, Map.of(), List.of());
    }

    public static ManagedXml of(BpmnComponent component, Collection<String> extraElements, Map<String, Collection<String>> extraNestedElements,
                                Collection<String> extraAttributes) {
        return of(component, extraElements, extraNestedElements, extraAttributes, input -> true, Set.of());
    }

    // extraNestedElements: element names owned within a parent declared only via extraElements.
    // An object input's property attributes are owned only while liveInput holds for it, and never for unwrittenProperties.
    public static ManagedXml of(BpmnComponent component, Collection<String> extraElements, Map<String, Collection<String>> extraNestedElements,
                                Collection<String> extraAttributes, Predicate<BpmnComponent.InputVariable> liveInput, Collection<String> unwrittenProperties) {
        ManagedXml managed = of(component == null ? null : component.getRequiredInputs(), liveInput, unwrittenProperties);
        if (extraElements != null) managed.elements.addAll(extraElements);
        if (extraAttributes != null) managed.attributes.addAll(extraAttributes);
        if (extraNestedElements != null) {
            extraNestedElements.forEach((parent, children) ->
                    managed.nested.merge(parent, of(Set.of(), children), ManagedXml::union));
        }
        return managed;
    }

    // For XML not backed by any declared input (e.g. multi-instance loop characteristics).
    static ManagedXml of(Collection<String> attributes, Collection<String> elements) {
        ManagedXml managed = new ManagedXml();
        managed.attributes.addAll(attributes);
        managed.elements.addAll(elements);
        return managed;
    }

    static ManagedXml of(List<BpmnComponent.InputVariable> definitions) {
        return of(definitions, input -> true, Set.of());
    }

    private static ManagedXml of(List<BpmnComponent.InputVariable> definitions, Predicate<BpmnComponent.InputVariable> liveInput, Collection<String> unwrittenProperties) {
        ManagedXml managed = new ManagedXml();
        if (definitions == null) return managed;
        for (BpmnComponent.InputVariable definition : definitions) {
            String lookupName = definition.getAlias() != null ? definition.getAlias() : definition.getName();
            if (RETRY_CYCLE_INPUT.equals(definition.getName())) managed.elements.add(RETRY_CYCLE_ELEMENT);
            List<BpmnComponent.InputVariable> properties = definition.getProperties();
            if (properties != null && !properties.isEmpty()) {
                managed.elements.add(lookupName);
                managed.nested.merge(lookupName, of(properties), ManagedXml::union);
                if (definition.getType() != BpmnComponentVariableType.Array && liveInput.test(definition)) {
                    for (BpmnComponent.InputVariable property : properties) {
                        if (unwrittenProperties.contains(property.getName())) continue;
                        managed.attributes.add(property.getAlias() != null ? property.getAlias() : property.getName());
                    }
                }
            } else {
                managed.attributes.add(lookupName);
                managed.elements.add(lookupName);
            }
        }
        return managed;
    }

    private static ManagedXml union(ManagedXml a, ManagedXml b) {
        ManagedXml merged = new ManagedXml();
        merged.attributes.addAll(a.attributes);
        merged.attributes.addAll(b.attributes);
        merged.elements.addAll(a.elements);
        merged.elements.addAll(b.elements);
        merged.nested.putAll(a.nested);
        b.nested.forEach((k, v) -> merged.nested.merge(k, v, ManagedXml::union));
        return merged;
    }

    public boolean ownsAttribute(String localName) {
        return attributes.contains(localName);
    }

    public boolean ownsElement(String localName) {
        return elements.contains(localName);
    }

    /** Names owned inside an element of the given name; nothing is owned for elements without a declared input. */
    public ManagedXml within(String elementName) {
        return nested.getOrDefault(elementName, new ManagedXml());
    }
}
