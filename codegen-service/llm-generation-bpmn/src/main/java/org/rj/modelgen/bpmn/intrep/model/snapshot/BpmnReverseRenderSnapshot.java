package org.rj.modelgen.bpmn.intrep.model.snapshot;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.rj.modelgen.bpmn.intrep.model.ElementConnection;

import java.util.*;

// What reverse rendering saw in the source BPMN, keyed by element id; used at render time to emit untouched content as-is and tell existing elements apart from new ones.
@JsonIgnoreProperties(ignoreUnknown = true)
public class BpmnReverseRenderSnapshot {

    private Map<String, NodeSnapshot> nodes = new LinkedHashMap<>();
    private ModelSnapshot model = new ModelSnapshot();

    public Map<String, NodeSnapshot> getNodes() {
        return nodes;
    }

    public void setNodes(Map<String, NodeSnapshot> nodes) {
        this.nodes = nodes;
    }

    public ModelSnapshot getModel() {
        return model;
    }

    public void setModel(ModelSnapshot model) {
        this.model = model;
    }

    @JsonIgnore
    public Optional<NodeSnapshot> findNode(String id) {
        return id == null ? Optional.empty() : Optional.ofNullable(nodes.get(id));
    }

    @JsonIgnore
    public NodeSnapshot getOrCreateNode(String id) {
        return nodes.computeIfAbsent(id, k -> new NodeSnapshot());
    }

    // A connection with no remaining original id to reuse is new and gets a fresh id at render time.
    @JsonIgnore
    public void restoreSequenceFlowIds(String ownerId, Collection<ElementConnection> connections) {
        if (connections == null) return;
        var owner = findNode(ownerId);
        if (owner.isEmpty()) return;
        Set<String> used = new HashSet<>();
        connections.stream().map(ElementConnection::getSequenceFlowId).filter(Objects::nonNull).forEach(used::add);
        for (ElementConnection connection : connections) {
            if (connection.getSequenceFlowId() != null || connection.getTargetNode() == null) continue;
            owner.get().getSequenceFlowIds().getOrDefault(connection.getTargetNode(), List.of()).stream()
                    .filter(used::add)
                    .findFirst()
                    .ifPresent(connection::setSequenceFlowId);
        }
    }
}
