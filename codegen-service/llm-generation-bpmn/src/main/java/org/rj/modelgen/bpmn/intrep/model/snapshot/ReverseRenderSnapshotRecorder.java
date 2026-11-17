package org.rj.modelgen.bpmn.intrep.model.snapshot;

import org.camunda.bpm.model.bpmn.BpmnModelInstance;
import org.rj.modelgen.bpmn.intrep.model.BoundaryEventAttachment;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.bpmn.intrep.model.ElementConnection;
import org.rj.modelgen.bpmn.intrep.model.ElementNode;
import org.rj.modelgen.bpmn.intrep.model.ElementNodeInput;
import org.rj.modelgen.llm.util.Util;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.w3c.dom.Attr;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.rj.modelgen.bpmn.generation.BpmnConstants.NodeTypes.PROCESS_CONFIG;
import static org.rj.modelgen.bpmn.intrep.model.snapshot.SnapshotXml.*;

public final class ReverseRenderSnapshotRecorder {

    private static final Logger LOG = LoggerFactory.getLogger(ReverseRenderSnapshotRecorder.class);
    private static final Set<String> MODELLED_ROOT_ELEMENTS = Set.of("process", "collaboration", "message", "error");
    private static final Set<String> PROCESS_ARTIFACTS = Set.of("group", "textAnnotation", "association");

    private ReverseRenderSnapshotRecorder() {
    }

    public static BpmnReverseRenderSnapshot record(BpmnModelInstance source, BpmnIntermediateModel model) {
        BpmnReverseRenderSnapshot snapshot = new BpmnReverseRenderSnapshot();
        try {
            Document document = withoutSchemaDefaults((Document) source.getDocument().getDomSource().getNode());
            Map<String, Element> elementsById = indexById(document);
            Element process = childElements(document.getDocumentElement()).stream()
                    .filter(e -> BPMN_NS.equals(e.getNamespaceURI()) && "process".equals(e.getLocalName()))
                    .findFirst()
                    .orElse(null);
            model.getAllNodesRecursive().forEach(node -> recordNode(snapshot, node, elementsById, process));
            if (model.hasSubModels()) {
                for (BpmnIntermediateModel subModel : model.getSubModels()) {
                    String subProcessElementId = subModel.getSubProcessConfig() == null ? null : subModel.getSubProcessConfig().getSubProcessId();
                    Element element = subProcessElementId == null ? null : elementsById.get(subProcessElementId);
                    if (element != null && snapshot.findNode(subProcessElementId).isEmpty()) {
                        var nodeSnapshot = snapshot.getOrCreateNode(subProcessElementId);
                        nodeSnapshot.setElementType("subProcess");
                        nodeSnapshot.setElementXml(serializeWithoutFlowChildren(element));
                    }
                }
            }
            recordModel(snapshot, document);
        } catch (RuntimeException e) {
            LOG.warn("Could not record reverse render snapshot; unedited content may not be preserved exactly", e);
        }
        return snapshot;
    }

    private static void recordNode(BpmnReverseRenderSnapshot snapshot, ElementNode node, Map<String, Element> elementsById, Element process) {
        if (node.getId() == null) return;
        var nodeSnapshot = snapshot.getOrCreateNode(node.getId());
        nodeSnapshot.setElementType(node.getElementType());
        nodeSnapshot.setDescription(node.getDescription());
        nodeSnapshot.setIterationConfig(node.getIterationConfig());
        recordInputs(nodeSnapshot, node.getInputs(), InputKeys.ROOT, node.getUniqueElementIdName());
        recordSequenceFlowIds(nodeSnapshot, node.getConnectedTo());

        Element element = PROCESS_CONFIG.equals(node.getElementType()) ? process : elementsById.get(node.getId());
        if (element != null) nodeSnapshot.setElementXml(serializeWithoutFlowChildren(element));

        if (node.getEvents() == null) return;
        for (BoundaryEventAttachment event : node.getEvents()) {
            if (event.getId() == null) continue;
            var eventSnapshot = snapshot.getOrCreateNode(event.getId());
            eventSnapshot.setElementType(event.getEventType());
            recordInputs(eventSnapshot, event.getInputs(), InputKeys.ROOT, null);
            recordSequenceFlowIds(eventSnapshot, event.getConnectedTo());
            Element eventElement = elementsById.get(event.getId());
            if (eventElement != null) eventSnapshot.setElementXml(serializeWithoutFlowChildren(eventElement));
        }
    }

    private static void recordSequenceFlowIds(NodeSnapshot nodeSnapshot, Collection<ElementConnection> connections) {
        if (connections == null) return;
        for (ElementConnection connection : connections) {
            if (connection.getTargetNode() == null || connection.getSequenceFlowId() == null) continue;
            nodeSnapshot.getSequenceFlowIds().computeIfAbsent(connection.getTargetNode(), k -> new ArrayList<>()).add(connection.getSequenceFlowId());
        }
    }

    private static void recordInputs(NodeSnapshot nodeSnapshot, List<ElementNodeInput> inputs, String parentKey, String stableIdName) {
        if (inputs == null) return;
        List<String> keys = InputKeys.keysFor(inputs, parentKey, stableIdName);
        for (int i = 0; i < inputs.size(); i++) {
            ElementNodeInput input = inputs.get(i);
            if (input.hasProperties()) {
                recordInputs(nodeSnapshot, input.getProperties(), keys.get(i), stableIdName);
            } else if (input.getValue() != null) {
                String raw = input.getRawValue() != null ? input.getRawValue() : input.getValue();
                nodeSnapshot.getInputs().add(new InputValue(keys.get(i), input.getValue(), raw, input.getVariableSource()));
            }
        }
    }

    private static void recordModel(BpmnReverseRenderSnapshot snapshot, Document document) {
        ModelSnapshot modelSnapshot = snapshot.getModel();
        Element definitions = document.getDocumentElement();
        modelSnapshot.setDefinitionsXml(serializeShallow(definitions));
        Set<String> artifactIds = new HashSet<>();

        for (Element root : childElements(definitions)) {
            if (!BPMN_NS.equals(root.getNamespaceURI())) continue;
            switch (root.getLocalName()) {
                case "process" -> {
                    for (Element child : childElements(root)) {
                        if (BPMN_NS.equals(child.getNamespaceURI()) && PROCESS_ARTIFACTS.contains(child.getLocalName())) {
                            modelSnapshot.getProcessArtifactsXml().add(serialize(child));
                            artifactIds.add(child.getAttribute("id"));
                        }
                    }
                }
                case "collaboration" -> {
                    for (Element child : childElements(root)) {
                        if (!"participant".equals(child.getLocalName())) {
                            modelSnapshot.getCollaborationArtifactsXml().add(serialize(child));
                            artifactIds.add(child.getAttribute("id"));
                        }
                    }
                }
                case "message" -> {
                    String name = root.getAttribute("name");
                    if (!name.isEmpty()) {
                        modelSnapshot.getMessageNames().add(name);
                        String id = root.getAttribute("id");
                        if (!id.isEmpty()) modelSnapshot.getMessageIdsByName().putIfAbsent(name, id);
                    }
                }
                case "error" -> {
                    String id = root.getAttribute("id");
                    if (id.isEmpty()) break;
                    boolean codeless = root.getAttribute("errorCode").isEmpty();
                    String code = codeless ? id : root.getAttribute("errorCode");
                    if (modelSnapshot.getErrorIdsByCode().putIfAbsent(code, id) != null) {
                        modelSnapshot.getRootElementsXml().add(serialize(root));
                        break;
                    }
                    if (codeless) modelSnapshot.getCodelessErrorIds().add(id);
                    if (root.hasAttribute("name")) modelSnapshot.getErrorNamesByCode().put(code, root.getAttribute("name"));
                }
                default -> {
                    if (!MODELLED_ROOT_ELEMENTS.contains(root.getLocalName())) modelSnapshot.getRootElementsXml().add(serialize(root));
                }
            }
        }

        NodeList diagramElements = document.getElementsByTagNameNS(BPMNDI_NS, "*");
        for (int i = 0; i < diagramElements.getLength(); i++) {
            Element diagramElement = (Element) diagramElements.item(i);
            if (artifactIds.contains(diagramElement.getAttribute("bpmnElement"))) {
                modelSnapshot.getDiagramArtifactsXml().add(serialize(diagramElement));
            }
        }
    }

    // Drops attribute values schema validation filled in (e.g. completionQuantity="1") that were never in the source.
    private static Document withoutSchemaDefaults(Document parsed) {
        Document copy = (Document) parsed.cloneNode(true);
        stripUnspecifiedAttributes(parsed.getDocumentElement(), copy.getDocumentElement());
        return copy;
    }

    private static void stripUnspecifiedAttributes(Element parsed, Element copy) {
        var attributes = parsed.getAttributes();
        for (int i = 0; i < attributes.getLength(); i++) {
            var attr = (Attr) attributes.item(i);
            if (!attr.getSpecified()) {
                if (attr.getNamespaceURI() == null) copy.removeAttribute(attr.getName());
                else copy.removeAttributeNS(attr.getNamespaceURI(), attr.getLocalName());
            }
        }
        List<Element> parsedChildren = childElements(parsed);
        List<Element> copiedChildren = childElements(copy);
        for (int i = 0; i < parsedChildren.size() && i < copiedChildren.size(); i++) {
            stripUnspecifiedAttributes(parsedChildren.get(i), copiedChildren.get(i));
        }
    }

    private static Map<String, Element> indexById(Document document) {
        Map<String, Element> elements = new HashMap<>();
        NodeList all = document.getElementsByTagNameNS("*", "*");
        for (int i = 0; i < all.getLength(); i++) {
            Element element = (Element) all.item(i);
            String id = element.getAttribute("id");
            if (!id.isEmpty() && BPMN_NS.equals(element.getNamespaceURI())) elements.putIfAbsent(id, element);
        }
        return elements;
    }
}
