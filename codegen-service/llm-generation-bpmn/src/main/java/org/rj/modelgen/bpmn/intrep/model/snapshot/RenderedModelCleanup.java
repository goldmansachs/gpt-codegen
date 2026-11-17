package org.rj.modelgen.bpmn.intrep.model.snapshot;

import org.camunda.bpm.model.bpmn.BpmnModelInstance;
import org.camunda.bpm.model.bpmn.instance.Message;
import org.camunda.bpm.model.xml.instance.DomElement;
import org.camunda.bpm.model.xml.instance.ModelElementInstance;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.bpmn.intrep.model.NodeOrigin;
import org.w3c.dom.Element;

import java.util.ArrayList;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import static org.rj.modelgen.bpmn.generation.BpmnConstants.NodeTypes.PROCESS_CONFIG;

// Removes what the BPMN builder adds on its own to existing elements: schema-default attributes, a name copied from
// the id, and generated ids on expression elements.
public final class RenderedModelCleanup {

    private static final Map<String, String> SCHEMA_DEFAULTS = Map.ofEntries(
            Map.entry("isInterrupting", "true"), Map.entry("cancelActivity", "true"), Map.entry("parallelMultiple", "false"),
            Map.entry("isForCompensation", "false"), Map.entry("startQuantity", "1"), Map.entry("completionQuantity", "1"),
            Map.entry("gatewayDirection", "Unspecified"), Map.entry("instantiate", "false"), Map.entry("triggeredByEvent", "false"),
            Map.entry("implementation", "##WebService"));
    private static final Set<String> EXPRESSION_ELEMENTS = Set.of("conditionExpression", "condition", "timeCycle", "timeDate",
            "timeDuration", "completionCondition", "loopCardinality", "multiInstanceLoopCharacteristics", "standardLoopCharacteristics");
    private static final Pattern GENERATED_ID = Pattern.compile("[A-Za-z]+_[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    private RenderedModelCleanup() {
    }

    public static void apply(BpmnModelInstance modelInstance, BpmnIntermediateModel model, BpmnReverseRenderSnapshot snapshot) {
        removeGeneratedExpressionIds(modelInstance.getDocument().getRootElement());
        reconcileMessageIds(modelInstance, snapshot);
        reconcileErrors(modelInstance, snapshot);
        model.getAllNodesRecursive().forEach(node -> {
            if (node.getOrigin() == NodeOrigin.EXISTING && PROCESS_CONFIG.equals(node.getElementType())) {
                removeEmptyExtensionElements(SnapshotXml.topLevelProcess(modelInstance), snapshot == null ? null : snapshot.getNodes().values().stream()
                        .filter(n -> PROCESS_CONFIG.equals(n.getElementType()))
                        .findFirst()
                        .map(NodeSnapshot::getElementXml)
                        .map(SnapshotXml::parseElement)
                        .orElse(null));
            } else if (node.getOrigin() == NodeOrigin.EXISTING) {
                cleanExisting(modelInstance.getModelElementById(node.getId()), node.getId(), node.getName(), snapshot);
            }
            if (node.getEvents() != null) {
                node.getEvents().stream()
                        .filter(event -> event.getOrigin() == NodeOrigin.EXISTING)
                        .forEach(event -> cleanExisting(modelInstance.getModelElementById(event.getId()), event.getId(), event.getName(), snapshot));
            }
        });
    }

    // A render mints fresh <bpmn:message> ids; renaming them back before UnmodelledXmlMerger runs lets Camunda update
    // every messageRef and lets the merge recognize the message instead of restoring a duplicate.
    private static void reconcileMessageIds(BpmnModelInstance modelInstance, BpmnReverseRenderSnapshot snapshot) {
        if (snapshot == null) return;
        Map<String, String> originalIdsByName = snapshot.getModel().getMessageIdsByName();
        if (originalIdsByName.isEmpty()) return;
        for (Message message : new ArrayList<>(modelInstance.getModelElementsByType(Message.class))) {
            String originalId = originalIdsByName.get(message.getName());
            if (originalId != null && !originalId.equals(message.getId()) && modelInstance.getModelElementById(originalId) == null) {
                message.setId(originalId);
            }
        }
    }

    // Same for <bpmn:error>, so an errorRef on a restored source event still points at its original error.
    private static void reconcileErrors(BpmnModelInstance modelInstance, BpmnReverseRenderSnapshot snapshot) {
        if (snapshot == null) return;
        var model = snapshot.getModel();
        for (var error : new ArrayList<>(modelInstance.getModelElementsByType(org.camunda.bpm.model.bpmn.instance.Error.class))) {
            String code = error.getErrorCode();
            String originalId = model.getErrorIdsByCode().get(code);
            if (originalId != null && !originalId.equals(error.getId()) && modelInstance.getModelElementById(originalId) == null) {
                error.setId(originalId);
            }
            String originalName = model.getErrorNamesByCode().get(code);
            boolean codeless = originalId != null && originalId.equals(error.getId()) && model.getCodelessErrorIds().contains(originalId);
            if (originalName != null) error.setName(originalName);
            else if (codeless) error.getDomElement().removeAttribute("name");
            if (codeless) error.getDomElement().removeAttribute("errorCode");
        }
    }

    private static void cleanExisting(ModelElementInstance instance, String id, String name, BpmnReverseRenderSnapshot snapshot) {
        if (instance == null) return;
        DomElement element = instance.getDomElement();
        Element original = snapshot == null ? null : snapshot.findNode(id)
                .map(NodeSnapshot::getElementXml)
                .map(SnapshotXml::parseElement)
                .orElse(null);

        SCHEMA_DEFAULTS.forEach((attribute, defaultValue) -> {
            if (defaultValue.equals(element.getAttribute(attribute)) && (original == null || !original.hasAttribute(attribute))) {
                element.removeAttribute(attribute);
            }
        });

        boolean nameAbsentInSource = original != null ? !original.hasAttribute("name") : id != null && id.equals(name);
        if (nameAbsentInSource && id != null && id.equals(element.getAttribute("name"))) {
            element.removeAttribute("name");
        }
        removeEmptyExtensionElements(element, original);
    }

    private static void removeEmptyExtensionElements(DomElement element, Element original) {
        if (element == null) return;
        boolean sourceHadOne = original != null && SnapshotXml.childElements(original).stream().anyMatch(c -> "extensionElements".equals(c.getLocalName()));
        if (sourceHadOne) return;
        element.getChildElements().stream()
                .filter(c -> "extensionElements".equals(c.getLocalName()) && c.getChildElements().isEmpty())
                .toList()
                .forEach(element::removeChild);
    }

    private static void removeGeneratedExpressionIds(DomElement element) {
        if (EXPRESSION_ELEMENTS.contains(element.getLocalName()) || element.getLocalName().endsWith("EventDefinition")) {
            String id = element.getAttribute("id");
            if (id != null && GENERATED_ID.matcher(id).matches()) element.removeAttribute("id");
        }
        for (DomElement child : element.getChildElements()) {
            removeGeneratedExpressionIds(child);
        }
    }
}
