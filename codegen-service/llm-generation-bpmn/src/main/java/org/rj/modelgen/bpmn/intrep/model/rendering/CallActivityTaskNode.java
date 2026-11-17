package org.rj.modelgen.bpmn.intrep.model.rendering;

import com.fasterxml.jackson.annotation.JsonIgnore;
import org.camunda.bpm.model.bpmn.BpmnModelInstance;
import org.camunda.bpm.model.bpmn.builder.AbstractFlowNodeBuilder;
import org.camunda.bpm.model.bpmn.builder.CallActivityBuilder;
import org.camunda.bpm.model.bpmn.instance.CallActivity;
import org.camunda.bpm.model.bpmn.instance.FlowNode;
import org.camunda.bpm.model.xml.instance.DomDocument;
import org.camunda.bpm.model.xml.instance.DomElement;
import org.rj.modelgen.bpmn.component.BpmnComponent;
import org.rj.modelgen.bpmn.intrep.model.ElementNode;
import org.rj.modelgen.bpmn.intrep.model.ElementNodeInput;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import static org.camunda.bpm.model.bpmn.impl.BpmnModelConstants.ACTIVITI_NS;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.CallActivityTaskConstants.*;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.NodeTypes.TASK_CALL_ACTIVITY_TASK;

public class CallActivityTaskNode extends ElementNode {

    public CallActivityTaskNode() {
        super();
    }

    public CallActivityTaskNode(String id, String name) {
        super(id, name, TASK_CALL_ACTIVITY_TASK);
    }

    // Stable-id attribute a caller's own authoring convention puts on camunda:in/out mappings; null if it has none.
    @JsonIgnore
    protected String stableMappingIdAttribute() {
        return null;
    }

    @JsonIgnore
    @Override
    public <B extends AbstractFlowNodeBuilder<B, E>, E extends FlowNode> BpmnModelInstance render(
            AbstractFlowNodeBuilder<B, E> builder, BpmnComponent elementDefinition, String namespace) {

        CallActivityBuilder taskBuilder = builder.callActivity(id).name(name);
        CallActivity task = taskBuilder.getElement();
        configureTaskMetadata(task, namespace);

        String calledElement = findInput(CALLED_ELEMENT).map(ElementNodeInput::getValue).orElse("");
        task.setCalledElement(calledElement);

        List<ElementNodeInput> inputMappings = findAllInputs(INPUT_MAPPING);
        List<ElementNodeInput> outputMappings = findAllInputs(OUTPUT_MAPPING);
        String businessKey = resolveBusinessKey();
        boolean sendAllVariables = findInput(SEND_ALL_VARIABLES).map(i -> Boolean.parseBoolean(i.getValue())).orElse(false);
        boolean sendAllOutputVariables = findInput(SEND_ALL_OUTPUT_VARIABLES).map(i -> Boolean.parseBoolean(i.getValue())).orElse(false);

        if (!inputMappings.isEmpty() || !outputMappings.isEmpty() || businessKey != null || sendAllVariables || sendAllOutputVariables) {
            DomElement extensionRoot = getExtensionElements(task).getDomElement();
            DomDocument doc = extensionRoot.getDocument();

            for (ElementNodeInput mapping : inputMappings) {
                if (mapping.hasProperties()) extensionRoot.appendChild(mappingElement(doc, CAMUNDA_IN_ELEMENT, mapping, namespace));
            }
            if (sendAllVariables) extensionRoot.appendChild(variablesElement(doc, CAMUNDA_IN_ELEMENT));
            if (businessKey != null) {
                DomElement businessKeyElement = doc.createElement(ACTIVITI_NS, CAMUNDA_IN_ELEMENT);
                businessKeyElement.setAttribute(BUSINESS_KEY, businessKey);
                extensionRoot.appendChild(businessKeyElement);
            }
            for (ElementNodeInput mapping : outputMappings) {
                if (mapping.hasProperties()) extensionRoot.appendChild(mappingElement(doc, CAMUNDA_OUT_ELEMENT, mapping, namespace));
            }
            if (sendAllOutputVariables) extensionRoot.appendChild(variablesElement(doc, CAMUNDA_OUT_ELEMENT));
        }

        return taskBuilder.done();
    }

    private String resolveBusinessKey() {
        String value = findInput(BUSINESS_KEY).map(ElementNodeInput::getValue).orElse(null);
        if (value == null || value.isBlank() || "false".equalsIgnoreCase(value)) return null;
        return "true".equalsIgnoreCase(value) ? PROCESS_BUSINESS_KEY_EXPRESSION : value;
    }

    private DomElement mappingElement(DomDocument doc, String elementName, ElementNodeInput mapping, String namespace) {
        DomElement element = doc.createElement(ACTIVITI_NS, elementName);
        for (String attribute : List.of(SOURCE, SOURCE_EXPRESSION, TARGET)) {
            String value = mapping.findPropertyValueOrDefault(attribute, null);
            if (value != null && !value.isBlank()) element.setAttribute(attribute, value);
        }
        String stableIdAttribute = stableMappingIdAttribute();
        String stableId = stableIdAttribute == null ? null : mapping.findPropertyValueOrDefault(stableIdAttribute, null);
        if (stableId != null) element.setAttribute(namespace, stableIdAttribute, stableId);
        return element;
    }

    private static DomElement variablesElement(DomDocument doc, String elementName) {
        DomElement element = doc.createElement(ACTIVITI_NS, elementName);
        element.setAttribute(VARIABLES, VARIABLES_ALL);
        return element;
    }

    @JsonIgnore
    @Override
    public Collection<String> getManagedXmlElements() {
        return List.of(CAMUNDA_IN_ELEMENT, CAMUNDA_OUT_ELEMENT);
    }

    @JsonIgnore
    @Override
    protected List<ElementNodeInput> reverseRenderValues(DomElement dom, FlowNode flowNode, String namespace,
            BpmnComponent.InputVariable iv) {
        if (INPUT_MAPPING.equals(iv.getName()) && flowNode instanceof CallActivity) {
            return reverseRenderMappingElements(dom, iv, CAMUNDA_IN_ELEMENT, namespace);
        }
        if (OUTPUT_MAPPING.equals(iv.getName()) && flowNode instanceof CallActivity) {
            return reverseRenderMappingElements(dom, iv, CAMUNDA_OUT_ELEMENT, namespace);
        }
        if (BUSINESS_KEY.equals(iv.getName())) {
            return findChildElements(dom, CAMUNDA_IN_ELEMENT).stream()
                    .filter(e -> e.hasAttribute(BUSINESS_KEY))
                    .findFirst()
                    .map(e -> List.of(ElementNodeInput.createInputFromAttribute(BUSINESS_KEY,
                            PROCESS_BUSINESS_KEY_EXPRESSION.equals(e.getAttribute(BUSINESS_KEY)) ? "true" : e.getAttribute(BUSINESS_KEY), true)))
                    .orElse(List.of());
        }
        if (SEND_ALL_VARIABLES.equals(iv.getName())) {
            boolean all = findChildElements(dom, CAMUNDA_IN_ELEMENT).stream().anyMatch(e -> VARIABLES_ALL.equals(e.getAttribute(VARIABLES)));
            return all ? List.of(ElementNodeInput.createConstant(SEND_ALL_VARIABLES, "true")) : List.of();
        }
        if (SEND_ALL_OUTPUT_VARIABLES.equals(iv.getName())) {
            boolean all = findChildElements(dom, CAMUNDA_OUT_ELEMENT).stream().anyMatch(e -> VARIABLES_ALL.equals(e.getAttribute(VARIABLES)));
            return all ? List.of(ElementNodeInput.createConstant(SEND_ALL_OUTPUT_VARIABLES, "true")) : List.of();
        }
        return super.reverseRenderValues(dom, flowNode, namespace, iv);
    }

    private List<ElementNodeInput> reverseRenderMappingElements(DomElement dom, BpmnComponent.InputVariable iv, String elementLocalName, String namespace) {
        List<ElementNodeInput> result = new ArrayList<>();
        String stableIdAttribute = stableMappingIdAttribute();
        for (DomElement childElement : findChildElements(dom, elementLocalName)) {
            if (childElement.hasAttribute(BUSINESS_KEY) || childElement.hasAttribute(VARIABLES)) continue;

            List<ElementNodeInput> subProperties = new ArrayList<>();
            for (String attribute : List.of(SOURCE, SOURCE_EXPRESSION, TARGET)) {
                if (childElement.hasAttribute(attribute)) {
                    // getAttribute returns null for a present-but-empty attribute, even though hasAttribute is true
                    String value = childElement.getAttribute(attribute);
                    subProperties.add(ElementNodeInput.createInputFromAttribute(attribute, value != null ? value : "", true));
                }
            }
            if (stableIdAttribute != null && childElement.hasAttribute(namespace, stableIdAttribute)) {
                subProperties.add(ElementNodeInput.createConstant(stableIdAttribute, childElement.getAttribute(namespace, stableIdAttribute)));
            }
            if (!subProperties.isEmpty()) {
                ElementNodeInput entry = new ElementNodeInput();
                entry.setName(iv.getName());
                entry.setProperties(subProperties);
                result.add(entry);
            }
        }
        return result;
    }
}
