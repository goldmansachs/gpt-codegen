package org.rj.modelgen.bpmn.models.generation.validation;

import org.junit.jupiter.api.Test;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.bpmn.intrep.model.ElementConnection;
import org.rj.modelgen.bpmn.intrep.model.ElementNode;
import org.rj.modelgen.bpmn.intrep.model.ElementNodeInput;
import org.rj.modelgen.bpmn.intrep.model.SubProcessConfig;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.rj.modelgen.bpmn.models.generation.validation.ValidateBpmnModel.ancestorsOf;

class ValidateBpmnModelAncestorsOfTest {

    private static ElementNode node(String id, String... targets) {
        ElementNode node = new ElementNode(id, id, "task");
        node.setConnectedTo(List.of(targets).stream().map(t -> {
            ElementConnection c = new ElementConnection();
            c.setTargetNode(t);
            return c;
        }).toList());
        return node;
    }

    @Test
    void aNodeInsideASubprocessIsAnAncestorOfWhateverRunsAfterTheSubprocess() {
        BpmnIntermediateModel model = new BpmnIntermediateModel();
        model.setNodes(List.of(node("Start", "SubProcess_1"), node("SubProcess_1", "After"), node("After")));

        BpmnIntermediateModel subModel = new BpmnIntermediateModel();
        SubProcessConfig config = new SubProcessConfig();
        config.setSubProcessId("SubProcess_1");
        subModel.setSubProcessConfig(config);
        subModel.setNodes(List.of(node("Internal_1", "Internal_2"), node("Internal_2")));
        model.setSubModels(List.of(subModel));

        assertTrue(ancestorsOf(model, "After").contains("Internal_2"),
                "a node inside the subprocess must count as running before a node after it");
        assertTrue(ancestorsOf(model, "After").contains("Internal_1"));
    }

    @Test
    void aNodeInsideALaterSubprocessSeesWhatPrecedesTheContainerAsAnAncestorToo() {
        BpmnIntermediateModel model = new BpmnIntermediateModel();
        model.setNodes(List.of(node("Before", "SubProcess_1"), node("SubProcess_1")));

        BpmnIntermediateModel subModel = new BpmnIntermediateModel();
        SubProcessConfig config = new SubProcessConfig();
        config.setSubProcessId("SubProcess_1");
        subModel.setSubProcessConfig(config);
        subModel.setNodes(List.of(node("Internal_1")));
        model.setSubModels(List.of(subModel));

        assertTrue(ancestorsOf(model, "Internal_1").contains("Before"),
                "a node that precedes the subprocess container must count as running before anything inside it");
    }

    @Test
    void aNodeInsideANestedSubprocessIsAnAncestorOfWhateverRunsAfterTheOuterSubprocess() {
        // subModels is flat, not a tree: the nested container appears as a node of the outer subprocess.
        BpmnIntermediateModel model = new BpmnIntermediateModel();
        model.setNodes(List.of(node("Start", "Outer"), node("Outer", "After"), node("After")));

        BpmnIntermediateModel outerSubModel = new BpmnIntermediateModel();
        SubProcessConfig outerConfig = new SubProcessConfig();
        outerConfig.setSubProcessId("Outer");
        outerSubModel.setSubProcessConfig(outerConfig);
        outerSubModel.setNodes(List.of(node("OuterStart", "Inner"), node("Inner")));

        BpmnIntermediateModel innerSubModel = new BpmnIntermediateModel();
        SubProcessConfig innerConfig = new SubProcessConfig();
        innerConfig.setSubProcessId("Inner");
        innerSubModel.setSubProcessConfig(innerConfig);
        innerSubModel.setNodes(List.of(node("DeeplyNested")));

        model.setSubModels(List.of(outerSubModel, innerSubModel));

        assertTrue(ancestorsOf(model, "After").contains("DeeplyNested"),
                "a node two subprocess levels deep must still count as running before a node after the outer subprocess");
    }

    @Test
    void aNodeOutsideTheSubprocessIsNotAFalseAncestor() {
        BpmnIntermediateModel model = new BpmnIntermediateModel();
        model.setNodes(List.of(node("Start", "SubProcess_1"), node("SubProcess_1", "After"), node("After"), node("Unrelated")));

        BpmnIntermediateModel subModel = new BpmnIntermediateModel();
        SubProcessConfig config = new SubProcessConfig();
        config.setSubProcessId("SubProcess_1");
        subModel.setSubProcessConfig(config);
        subModel.setNodes(List.of(node("Internal_1")));
        model.setSubModels(List.of(subModel));

        assertFalse(ancestorsOf(model, "After").contains("Unrelated"));
    }

    private static ElementNode callNode(String id, String subProcessId, String... targets) {
        ElementNode node = node(id, targets);
        node.setElementType("subprocessCallNode");
        ElementNodeInput input = new ElementNodeInput();
        input.setName("subProcessId");
        input.setValue(subProcessId);
        node.setInputs(List.of(input));
        return node;
    }

    private static BpmnIntermediateModel modelWithDistinctCallNodeId() {
        BpmnIntermediateModel model = new BpmnIntermediateModel();
        model.setNodes(List.of(node("Start", "callSP1"), callNode("callSP1", "SP1", "After"), node("After")));

        BpmnIntermediateModel subModel = new BpmnIntermediateModel();
        SubProcessConfig config = new SubProcessConfig();
        config.setSubProcessId("SP1");
        subModel.setSubProcessConfig(config);
        subModel.setNodes(List.of(node("Internal_1", "Internal_2"), node("Internal_2"), node("Internal_3")));
        model.setSubModels(List.of(subModel));
        return model;
    }

    @Test
    void whenTheCallNodeIdDiffersFromTheSubprocessIdEverythingAfterTheCallNodeSeesTheInternals() {
        var ancestors = ancestorsOf(modelWithDistinctCallNodeId(), "After");

        assertTrue(ancestors.containsAll(List.of("callSP1", "Start", "Internal_1", "Internal_2", "Internal_3")),
                "reads after the call node must be able to use anything the subprocess wrote: " + ancestors);
    }

    @Test
    void whenTheCallNodeIdDiffersFromTheSubprocessIdInternalsFollowTheCallNodesPredecessors() {
        var ancestors = ancestorsOf(modelWithDistinctCallNodeId(), "Internal_1");

        assertTrue(ancestors.containsAll(List.of("callSP1", "Start")), "internals must follow the real call node and what precedes it: " + ancestors);
        assertFalse(ancestors.contains("SP1"), "the subprocess id is not a node and must not appear as an ancestor");
    }

    @Test
    void unconnectedSiblingsInsideASubprocessAreNotAncestorsOfEachOther() {
        var model = modelWithDistinctCallNodeId();

        assertFalse(ancestorsOf(model, "Internal_3").contains("Internal_2"));
        assertFalse(ancestorsOf(model, "Internal_2").contains("Internal_3"));
        assertTrue(ancestorsOf(model, "Internal_2").contains("Internal_1"), "a sibling that really precedes it still counts");
        assertFalse(ancestorsOf(model, "Internal_1").contains("Internal_1"), "a node is never its own ancestor");
    }
}
