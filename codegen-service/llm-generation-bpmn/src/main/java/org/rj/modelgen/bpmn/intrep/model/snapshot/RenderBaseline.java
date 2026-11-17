package org.rj.modelgen.bpmn.intrep.model.snapshot;

import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.bpmn.intrep.model.ElementConnection;
import org.rj.modelgen.bpmn.intrep.model.ElementNode;
import org.rj.modelgen.bpmn.intrep.model.ElementNodeInput;
import org.rj.modelgen.bpmn.intrep.model.NodeOrigin;
import org.rj.modelgen.llm.util.Util;

import java.util.*;

import static org.rj.modelgen.bpmn.generation.BpmnConstants.NodeTypes.PROCESS_CONFIG;

// The model the user started from in a copilot edit; empty for fresh generation.
public final class RenderBaseline {

    private static final RenderBaseline NONE = new RenderBaseline(Map.of(), Map.of(), null);

    private final Map<String, String> elementTypes;
    private final Map<String, ElementNode> nodes;
    private final BpmnReverseRenderSnapshot snapshot;

    private RenderBaseline(Map<String, String> elementTypes, Map<String, ElementNode> nodes, BpmnReverseRenderSnapshot snapshot) {
        this.elementTypes = elementTypes;
        this.nodes = nodes;
        this.snapshot = snapshot;
    }

    public static RenderBaseline none() {
        return NONE;
    }

    public static RenderBaseline of(BpmnReverseRenderSnapshot snapshot, String serializedReverseRender) {
        Map<String, String> types = new HashMap<>();
        Map<String, ElementNode> nodes = new HashMap<>();
        if (snapshot != null) {
            snapshot.getNodes().forEach((id, node) -> types.put(id, node.getElementType()));
        }
        if (serializedReverseRender != null && !serializedReverseRender.isBlank()) {
            Util.tryDeserialize(serializedReverseRender, BpmnIntermediateModel.class).getValueIfPresent()
                    .ifPresent(model -> model.getAllNodesRecursive().forEach(node -> {
                        nodes.put(node.getId(), node);
                        if (snapshot != null) return;
                        types.put(node.getId(), node.getElementType());
                        if (node.getEvents() != null) node.getEvents().forEach(e -> types.put(e.getId(), e.getEventType()));
                    }));
        }
        return types.isEmpty() ? NONE : new RenderBaseline(types, nodes, snapshot);
    }

    // True for an existing node whose name, description, inputs, connections and boundary events are exactly as reverse rendering produced them.
    public boolean isUnchanged(ElementNode node) {
        if (originOf(node.getId(), node.getElementType()) != NodeOrigin.EXISTING) return false;
        ElementNode original = PROCESS_CONFIG.equals(node.getElementType())
                ? nodes.values().stream().filter(n -> PROCESS_CONFIG.equals(n.getElementType())).findFirst().orElse(null)
                : nodes.get(node.getId());
        if (!inputsUnchanged(node, original)) return false;
        if (original == null) return true;
        return Objects.equals(original.getName(), node.getName())
                && Objects.equals(original.getDescription(), node.getDescription())
                && Objects.equals(connectionsOf(original), connectionsOf(node))
                && Objects.equals(Util.serializeOrThrow(Optional.ofNullable(original.getEvents()).orElse(List.of())),
                Util.serializeOrThrow(Optional.ofNullable(node.getEvents()).orElse(List.of())));
    }

    private boolean inputsUnchanged(ElementNode node, ElementNode original) {
        Optional<NodeSnapshot> snapshotOpt = snapshotOf(node);
        if (snapshotOpt.isEmpty()) {
            return original != null && Objects.equals(Util.serializeOrThrow(inputsOf(original)), Util.serializeOrThrow(inputsOf(node)));
        }
        return snapshotOpt.get().matchesInputs(inputsOf(node), node.getUniqueElementIdName());
    }

    public void restoreSequenceFlowIds(String ownerId, Collection<ElementConnection> connections) {
        if (snapshot != null) snapshot.restoreSequenceFlowIds(ownerId, connections);
    }


    private static List<ElementNodeInput> inputsOf(ElementNode node) {
        return node.getInputs() == null ? List.of() : node.getInputs();
    }

    // Order-sensitive with no dedup, so reorders and repeated targets count as changes. sequenceFlowId is excluded
    // from the comparison since it's only restored after this check runs.
    private static List<ElementConnection> connectionsOf(ElementNode node) {
        return node.getConnectedTo() == null ? List.of() : List.copyOf(node.getConnectedTo());
    }

    public boolean sourceLackedInput(String id, String elementType, String inputName) {
        if (originOf(id, elementType) != NodeOrigin.EXISTING) return false;
        ElementNode original = nodes.get(id);
        return original != null && original.findInput(inputName).isEmpty();
    }

    public boolean isPresent() {
        return !elementTypes.isEmpty();
    }

    public NodeOrigin originOf(String id, String elementType) {
        if (!isPresent()) return NodeOrigin.GENERATED;
        if (PROCESS_CONFIG.equals(elementType)) {
            return elementTypes.containsValue(PROCESS_CONFIG) ? NodeOrigin.EXISTING : NodeOrigin.GENERATED;
        }
        return id != null && elementType != null && elementType.equals(elementTypes.get(id)) ? NodeOrigin.EXISTING : NodeOrigin.GENERATED;
    }

    /** The recorded source of an existing node of the same type. */
    public Optional<NodeSnapshot> snapshotOf(String id, String elementType) {
        if (snapshot == null || originOf(id, elementType) != NodeOrigin.EXISTING) return Optional.empty();
        if (PROCESS_CONFIG.equals(elementType)) {
            return snapshot.getNodes().values().stream().filter(n -> PROCESS_CONFIG.equals(n.getElementType())).findFirst();
        }
        return snapshot.findNode(id);
    }

    public Optional<NodeSnapshot> snapshotOf(ElementNode node) {
        return snapshotOf(node.getId(), node.getElementType());
    }

    public Optional<BpmnReverseRenderSnapshot> snapshot() {
        return Optional.ofNullable(snapshot);
    }
}
