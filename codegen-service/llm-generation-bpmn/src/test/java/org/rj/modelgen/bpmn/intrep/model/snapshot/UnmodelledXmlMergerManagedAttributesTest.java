package org.rj.modelgen.bpmn.intrep.model.snapshot;

import org.camunda.bpm.model.bpmn.Bpmn;
import org.camunda.bpm.model.bpmn.BpmnModelInstance;
import org.camunda.bpm.model.bpmn.instance.UserTask;
import org.junit.jupiter.api.Test;
import org.rj.modelgen.bpmn.component.BpmnComponentLibrary;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.bpmn.intrep.model.ElementNode;
import org.rj.modelgen.bpmn.intrep.model.ElementNodeInput;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class UnmodelledXmlMergerManagedAttributesTest {

    private static final String EXT_NS = "http://example.com/ext";
    private static final String TASK_ID = "UserTask_1";

    private static class OwningNode extends ElementNode {
        OwningNode() {
            super(TASK_ID, TASK_ID, "userTask");
        }

        @Override
        public Collection<String> getManagedXmlAttributes(Collection<String> sourceInputNames) {
            return List.of("assignee");
        }
    }

    // Owns assignee only when the source node had a configured input, so ownership can follow what the source held.
    private static class SourceAwareNode extends ElementNode {
        SourceAwareNode() {
            super(TASK_ID, TASK_ID, "userTask");
        }

        @Override
        public Collection<String> getManagedXmlAttributes(Collection<String> sourceInputNames) {
            return sourceInputNames.contains("configured") ? List.of("assignee") : List.of();
        }
    }

    private static BpmnModelInstance sourceWithAssignee() {
        BpmnModelInstance model = Bpmn.createExecutableProcess("P").startEvent().userTask(TASK_ID).endEvent().done();
        UserTask task = model.getModelElementById(TASK_ID);
        task.getDomElement().setAttribute(EXT_NS, "assignee", "jdoe");
        task.getDomElement().setAttribute(EXT_NS, "custom", "kept");
        return model;
    }

    private static BpmnIntermediateModel modelWith(ElementNode node, String marker) {
        ElementNodeInput input = new ElementNodeInput();
        input.setName("marker");
        input.setValue(marker);
        node.setInputs(new ArrayList<>(List.of(input)));
        BpmnIntermediateModel model = new BpmnIntermediateModel();
        model.setNodes(new ArrayList<>(List.of(node)));
        return model;
    }

    private static UserTask mergeEditedNode(ElementNode node) {
        BpmnIntermediateModel model = modelWith(node, "before");
        BpmnReverseRenderSnapshot snapshot = ReverseRenderSnapshotRecorder.record(sourceWithAssignee(), model);

        node.getInputs().get(0).setValue("after");
        BpmnModelInstance rendered = Bpmn.createExecutableProcess("P").startEvent().userTask(TASK_ID).endEvent().done();
        new UnmodelledXmlMerger(snapshot, BpmnComponentLibrary.defaultLibrary(), List.of(), EXT_NS).merge(rendered, model);
        return rendered.getModelElementById(TASK_ID);
    }

    @Test
    void anAttributeTheNodeDeclaresAsRendererOwnedIsNotRestoredWhenAnEditDropsIt() {
        UserTask task = mergeEditedNode(new OwningNode());

        assertNull(task.getDomElement().getAttribute(EXT_NS, "assignee"),
                "an attribute the renderer owns but didn't write this time was removed by the edit and must not come back");
        assertEquals("kept", task.getDomElement().getAttribute(EXT_NS, "custom"), "unrelated source attributes still carry over");
    }

    @Test
    void anUndeclaredAttributeIsStillRestoredOnAnEditedNode() {
        UserTask task = mergeEditedNode(new ElementNode(TASK_ID, TASK_ID, "userTask"));

        assertEquals("jdoe", task.getDomElement().getAttribute(EXT_NS, "assignee"));
    }

    @Test
    void aDeclaredAttributeIsStillRestoredVerbatimWhenTheNodeIsUntouched() {
        OwningNode node = new OwningNode();
        BpmnIntermediateModel model = modelWith(node, "same");
        BpmnReverseRenderSnapshot snapshot = ReverseRenderSnapshotRecorder.record(sourceWithAssignee(), model);

        BpmnModelInstance rendered = Bpmn.createExecutableProcess("P").startEvent().userTask(TASK_ID).endEvent().done();
        new UnmodelledXmlMerger(snapshot, BpmnComponentLibrary.defaultLibrary(), List.of(), EXT_NS).merge(rendered, model);

        UserTask task = rendered.getModelElementById(TASK_ID);
        assertEquals("jdoe", task.getDomElement().getAttribute(EXT_NS, "assignee"));
    }

    private static UserTask mergeEditedNodeWithSourceInput(ElementNode node, boolean sourceHadConfiguredInput) {
        BpmnIntermediateModel model = modelWith(node, "before");
        if (sourceHadConfiguredInput) {
            ElementNodeInput configured = new ElementNodeInput();
            configured.setName("configured");
            configured.setValue("yes");
            node.getInputs().add(configured);
        }
        BpmnReverseRenderSnapshot snapshot = ReverseRenderSnapshotRecorder.record(sourceWithAssignee(), model);

        node.getInputs().removeIf(input -> "configured".equals(input.getName()));
        node.getInputs().get(0).setValue("after");
        BpmnModelInstance rendered = Bpmn.createExecutableProcess("P").startEvent().userTask(TASK_ID).endEvent().done();
        new UnmodelledXmlMerger(snapshot, BpmnComponentLibrary.defaultLibrary(), List.of(), EXT_NS).merge(rendered, model);
        return rendered.getModelElementById(TASK_ID);
    }

    @Test
    void ownershipCanFollowASourceInputThatWasPresent() {
        UserTask task = mergeEditedNodeWithSourceInput(new SourceAwareNode(), true);

        assertNull(task.getDomElement().getAttribute(EXT_NS, "assignee"));
    }

    @Test
    void ownershipCanFollowASourceInputThatWasAbsent() {
        UserTask task = mergeEditedNodeWithSourceInput(new SourceAwareNode(), false);

        assertEquals("jdoe", task.getDomElement().getAttribute(EXT_NS, "assignee"));
    }
}
