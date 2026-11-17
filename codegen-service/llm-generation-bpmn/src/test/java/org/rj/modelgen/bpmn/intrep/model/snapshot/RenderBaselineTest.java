package org.rj.modelgen.bpmn.intrep.model.snapshot;

import org.junit.jupiter.api.Test;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.bpmn.intrep.model.ElementConnection;
import org.rj.modelgen.bpmn.intrep.model.ElementNode;
import org.rj.modelgen.bpmn.intrep.model.ElementNodeInput;
import org.rj.modelgen.bpmn.intrep.model.NodeOrigin;
import org.rj.modelgen.llm.util.Util;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RenderBaselineTest {

    private static ElementNode node(String id, ElementConnection... connections) {
        ElementNode node = new ElementNode(id, id, "serviceTask");
        node.setConnectedTo(List.of(connections));
        return node;
    }

    private static String serialize(ElementNode... nodes) {
        BpmnIntermediateModel model = new BpmnIntermediateModel();
        model.setNodes(new ArrayList<>(List.of(nodes)));
        model.setSubModels(new ArrayList<>());
        return Util.serializeOrThrow(model);
    }

    @Test
    void restoreSequenceFlowIdsGivesEachConnectionItsOwnOriginalId() {
        BpmnReverseRenderSnapshot snapshot = new BpmnReverseRenderSnapshot();
        var nodeSnapshot = snapshot.getOrCreateNode("Gateway_1");
        nodeSnapshot.setElementType("serviceTask");
        nodeSnapshot.getSequenceFlowIds().put("Task_a", List.of("Flow_high", "Flow_urgent"));
        nodeSnapshot.getSequenceFlowIds().put("Task_b", List.of("Flow_other"));

        ElementNode original = node("Gateway_1");
        RenderBaseline baseline = RenderBaseline.of(snapshot, serialize(original));

        var first = new ElementConnection("Task_a", "first");
        var second = new ElementConnection("Task_a", "second");
        var other = new ElementConnection("Task_b", null);
        var added = new ElementConnection("Task_c", null);
        baseline.restoreSequenceFlowIds("Gateway_1", List.of(first, second, other, added));

        assertEquals("Flow_high", first.getSequenceFlowId());
        assertEquals("Flow_urgent", second.getSequenceFlowId(), "a second branch to the same target must not reuse the first's id");
        assertEquals("Flow_other", other.getSequenceFlowId());
        assertNull(added.getSequenceFlowId(), "a connection reverse rendering never saw is new");
    }

    @Test
    void restoreSequenceFlowIdsKeepsAnIdAlreadySetAndDoesNotHandItOutAgain() {
        BpmnReverseRenderSnapshot snapshot = new BpmnReverseRenderSnapshot();
        var nodeSnapshot = snapshot.getOrCreateNode("Gateway_1");
        nodeSnapshot.setElementType("serviceTask");
        nodeSnapshot.getSequenceFlowIds().put("Task_a", List.of("Flow_high", "Flow_urgent"));
        RenderBaseline baseline = RenderBaseline.of(snapshot, serialize(node("Gateway_1")));

        var unrestored = new ElementConnection("Task_a", null);
        var alreadySet = new ElementConnection("Task_a", null);
        alreadySet.setSequenceFlowId("Flow_high");
        baseline.restoreSequenceFlowIds("Gateway_1", List.of(unrestored, alreadySet));

        assertEquals("Flow_urgent", unrestored.getSequenceFlowId());
        assertEquals("Flow_high", alreadySet.getSequenceFlowId());
    }

    @Test
    void isUnchangedDetectsAReorderedConnection() {
        BpmnReverseRenderSnapshot snapshot = new BpmnReverseRenderSnapshot();
        snapshot.getOrCreateNode("Gateway_1").setElementType("serviceTask");

        ElementNode original = node("Gateway_1", new ElementConnection("Task_a", null), new ElementConnection("Task_b", null));
        RenderBaseline baseline = RenderBaseline.of(snapshot, serialize(original));

        ElementNode reordered = node("Gateway_1", new ElementConnection("Task_b", null), new ElementConnection("Task_a", null));
        assertFalse(baseline.isUnchanged(reordered), "same targets in a different order must count as changed");

        ElementNode sameOrder = node("Gateway_1", new ElementConnection("Task_a", null), new ElementConnection("Task_b", null));
        assertTrue(baseline.isUnchanged(sameOrder));
    }

    @Test
    void isUnchangedDetectsADuplicateTargetInsteadOfCollapsingIt() {
        BpmnReverseRenderSnapshot snapshot = new BpmnReverseRenderSnapshot();
        snapshot.getOrCreateNode("Gateway_1").setElementType("serviceTask");

        ElementNode original = node("Gateway_1", new ElementConnection("Task_a", "first"), new ElementConnection("Task_a", "second"));
        RenderBaseline baseline = RenderBaseline.of(snapshot, serialize(original));

        ElementNode onlyOneBranch = node("Gateway_1", new ElementConnection("Task_a", "first"));
        assertFalse(baseline.isUnchanged(onlyOneBranch), "dropping one of two branches to the same target must count as changed");
    }

    @Test
    void isUnchangedIgnoresSequenceFlowIdSinceItIsRestoredAfterThisCheckRuns() {
        BpmnReverseRenderSnapshot snapshot = new BpmnReverseRenderSnapshot();
        snapshot.getOrCreateNode("Task_1").setElementType("serviceTask");

        ElementConnection originalConnection = new ElementConnection("Task_2", null);
        originalConnection.setSequenceFlowId("Flow_original");
        ElementNode original = node("Task_1", originalConnection);
        RenderBaseline baseline = RenderBaseline.of(snapshot, serialize(original));

        ElementNode regenerated = node("Task_1", new ElementConnection("Task_2", null));
        assertTrue(baseline.isUnchanged(regenerated));
    }

    @Test
    void isUnchangedDetectsARenameWithNoOtherChange() {
        BpmnReverseRenderSnapshot snapshot = new BpmnReverseRenderSnapshot();
        snapshot.getOrCreateNode("Task_1").setElementType("serviceTask");

        ElementNode original = node("Task_1");
        RenderBaseline baseline = RenderBaseline.of(snapshot, serialize(original));

        ElementNode renamed = new ElementNode("Task_1", "A new name", "serviceTask");
        assertFalse(baseline.isUnchanged(renamed), "a rename-only edit must count as a change");
    }

    // Rendering preparation resolves untouched EXPRESSION/SCRIPT inputs to raw form before isUnchanged runs.
    @Test
    void isUnchangedAcceptsAnInputAlreadyResolvedToItsRawForm() {
        BpmnReverseRenderSnapshot snapshot = new BpmnReverseRenderSnapshot();
        var nodeSnapshot = snapshot.getOrCreateNode("Task_1");
        nodeSnapshot.setElementType("serviceTask");
        nodeSnapshot.getInputs().add(new InputValue("expr", "getVariable('x')", "${payload.x}"));

        ElementNode original = node("Task_1");
        original.setInputs(new ArrayList<>(List.of(canonicalInput("expr", "getVariable('x')"))));
        RenderBaseline baseline = RenderBaseline.of(snapshot, serialize(original));

        ElementNode resolved = node("Task_1");
        resolved.setInputs(new ArrayList<>(List.of(canonicalInput("expr", "${payload.x}"))));
        assertTrue(baseline.isUnchanged(resolved), "an input already resolved to its recorded raw form must still count as unchanged");

        ElementNode genuinelyEdited = node("Task_1");
        genuinelyEdited.setInputs(new ArrayList<>(List.of(canonicalInput("expr", "${payload.y}"))));
        assertFalse(baseline.isUnchanged(genuinelyEdited), "a value matching neither the recorded canonical nor raw form is a real change");
    }

    private static ElementNodeInput canonicalInput(String name, String value) {
        ElementNodeInput input = new ElementNodeInput();
        input.setName(name);
        input.setValue(value);
        return input;
    }
}
