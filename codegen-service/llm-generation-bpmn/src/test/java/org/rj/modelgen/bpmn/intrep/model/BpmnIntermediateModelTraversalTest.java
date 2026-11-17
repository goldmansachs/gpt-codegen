package org.rj.modelgen.bpmn.intrep.model;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BpmnIntermediateModelTraversalTest {
    @Test
    void recursiveTraversalVisitsEveryNestedModel() {
        var root = modelWith("root");
        var child = modelWith("child");
        var grandchild = modelWith("grandchild");
        root.setSubModels(List.of(child));
        child.setSubModels(List.of(grandchild));
        assertEquals(List.of("root", "child", "grandchild"), root.getAllNodesRecursive().map(ElementNode::getId).toList());
    }

    @Test
    void absentChildSubmodelsAreEquivalentToAnEmptyList() {
        var root = modelWith("root");
        var child = modelWith("child");
        child.setSubModels(null);
        root.setSubModels(List.of(child));
        assertEquals(List.of("root", "child"), root.getAllNodesRecursive().map(ElementNode::getId).toList());
    }

    private static BpmnIntermediateModel modelWith(String id) {
        var model = new BpmnIntermediateModel();
        model.setNodes(List.of(new ElementNode(id, id, "scriptTask")));
        return model;
    }
}
