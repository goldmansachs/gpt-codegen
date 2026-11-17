package org.rj.modelgen.bpmn.intrep.model.snapshot;

import org.camunda.bpm.model.bpmn.Bpmn;
import org.camunda.bpm.model.bpmn.BpmnModelInstance;
import org.camunda.bpm.model.bpmn.instance.UserTask;
import org.junit.jupiter.api.Test;
import org.rj.modelgen.bpmn.component.BpmnComponent;
import org.rj.modelgen.bpmn.component.BpmnComponentLibrary;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.bpmn.intrep.model.ElementNode;
import org.rj.modelgen.bpmn.intrep.model.ElementNodeInput;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class UnmodelledXmlMergerObjectInputAttributesTest {

    private static final String EXT_NS = "http://example.com/ext";
    private static final String TASK_ID = "UserTask_1";

    // An object input whose properties render as attributes of the node element itself.
    private static BpmnComponentLibrary library() {
        BpmnComponent.InputVariable mode = new BpmnComponent.InputVariable("mode", "mode");
        BpmnComponent.InputVariable label = new BpmnComponent.InputVariable("label", "label");
        label.setAlias("labelText");
        BpmnComponent.InputVariable settings = new BpmnComponent.InputVariable("settings", "settings");
        settings.setProperties(List.of(mode, label));
        BpmnComponent component = new BpmnComponent();
        component.setName("userTask");
        component.setRequiredInputs(List.of(settings));
        return new BpmnComponentLibrary(List.of(component));
    }

    private static BpmnModelInstance source() {
        BpmnModelInstance model = Bpmn.createExecutableProcess("P").startEvent().userTask(TASK_ID).endEvent().done();
        UserTask task = model.getModelElementById(TASK_ID);
        task.getDomElement().setAttribute(EXT_NS, "mode", "A");
        task.getDomElement().setAttribute(EXT_NS, "labelText", "L");
        task.getDomElement().setAttribute(EXT_NS, "other", "kept");
        return model;
    }

    private static ElementNodeInput input(String name, String value) {
        ElementNodeInput input = new ElementNodeInput();
        input.setName(name);
        input.setValue(value);
        return input;
    }

    private static ElementNodeInput settings(String mode) {
        ElementNodeInput settings = new ElementNodeInput();
        settings.setName("settings");
        settings.setProperties(new ArrayList<>(List.of(input("mode", mode))));
        return settings;
    }

    private static class UnwrittenLabelNode extends ElementNode {
        UnwrittenLabelNode() {
            super(TASK_ID, TASK_ID, "userTask");
        }

        @Override
        public Collection<String> getUnwrittenAttributeProperties() {
            return List.of("label");
        }
    }

    // The source node held (or not) a settings input; the edit leaves the node holding (or not) one, and always changes the marker.
    private static UserTask touch(ElementNode node, boolean sourceHadSettings, boolean nodeHasSettings, boolean renderedWritesMode) {
        List<ElementNodeInput> before = new ArrayList<>(List.of(input("marker", "before")));
        if (sourceHadSettings) before.add(settings("A"));
        node.setInputs(before);
        BpmnIntermediateModel model = new BpmnIntermediateModel();
        model.setNodes(new ArrayList<>(List.of(node)));
        BpmnReverseRenderSnapshot snapshot = ReverseRenderSnapshotRecorder.record(source(), model);

        List<ElementNodeInput> after = new ArrayList<>(List.of(input("marker", "after")));
        if (nodeHasSettings) after.add(settings("A"));
        node.setInputs(after);

        BpmnModelInstance rendered = Bpmn.createExecutableProcess("P").startEvent().userTask(TASK_ID).endEvent().done();
        UserTask renderedTask = rendered.getModelElementById(TASK_ID);
        if (renderedWritesMode) renderedTask.getDomElement().setAttribute(EXT_NS, "mode", "A");
        new UnmodelledXmlMerger(snapshot, library(), List.of(), EXT_NS).merge(rendered, model);
        Bpmn.convertToString(rendered);
        return rendered.getModelElementById(TASK_ID);
    }

    @Test
    void attributesOfAnObjectInputTheNodeNeverHadAreKeptWhenTheNodeIsTouched() {
        UserTask task = touch(new ElementNode(TASK_ID, TASK_ID, "userTask"), false, false, false);

        assertEquals("A", task.getDomElement().getAttribute(EXT_NS, "mode"));
        assertEquals("L", task.getDomElement().getAttribute(EXT_NS, "labelText"));
        assertEquals("kept", task.getDomElement().getAttribute(EXT_NS, "other"));
    }

    @Test
    void attributesOfAnObjectInputTheEditRemovedAreClearedBecauseTheSourceHeldIt() {
        UserTask task = touch(new ElementNode(TASK_ID, TASK_ID, "userTask"), true, false, false);

        assertNull(task.getDomElement().getAttribute(EXT_NS, "mode"));
        assertNull(task.getDomElement().getAttribute(EXT_NS, "labelText"));
        assertEquals("kept", task.getDomElement().getAttribute(EXT_NS, "other"));
    }

    @Test
    void attributesOfAnObjectInputTheNodeHoldsAreOwnedByTheRenderer() {
        UserTask task = touch(new ElementNode(TASK_ID, TASK_ID, "userTask"), true, true, true);

        assertEquals("A", task.getDomElement().getAttribute(EXT_NS, "mode"));
        assertNull(task.getDomElement().getAttribute(EXT_NS, "labelText"), "the renderer owns it and did not write it");
    }

    @Test
    void aPropertyTheRendererNeverWritesIsCarriedOverEvenWhileTheNodeHoldsTheInput() {
        UserTask task = touch(new UnwrittenLabelNode(), true, true, true);

        assertEquals("A", task.getDomElement().getAttribute(EXT_NS, "mode"));
        assertEquals("L", task.getDomElement().getAttribute(EXT_NS, "labelText"));
    }
}
