package org.rj.modelgen.bpmn.intrep.model.snapshot;

import org.camunda.bpm.model.bpmn.Bpmn;
import org.camunda.bpm.model.bpmn.BpmnModelInstance;
import org.camunda.bpm.model.bpmn.instance.MultiInstanceLoopCharacteristics;
import org.camunda.bpm.model.bpmn.instance.UserTask;
import org.camunda.bpm.model.xml.instance.DomElement;
import org.junit.jupiter.api.Test;
import org.rj.modelgen.bpmn.component.BpmnComponentLibrary;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.bpmn.intrep.model.ElementNode;
import org.rj.modelgen.bpmn.intrep.model.ElementNodeInput;
import org.rj.modelgen.bpmn.intrep.model.IterationConfig;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class UnmodelledXmlMergerUnchangedCheckTest {

    private static final String ACTIVITI_NS = "http://activiti.org/bpmn";
    private static final String CUSTOM_NS = "http://example.com/custom";
    private static final String TASK_ID = "UserTask_1";

    private static IterationConfig iteration(String list) {
        IterationConfig config = new IterationConfig();
        config.setList(list);
        config.setItemInList("item");
        return config;
    }

    private static BpmnIntermediateModel modelWith(String description, IterationConfig iterationConfig) {
        ElementNode node = new ElementNode(TASK_ID, TASK_ID, "userTask");
        node.setDescription(description);
        node.setIterationConfig(iterationConfig);
        ElementNodeInput marker = new ElementNodeInput();
        marker.setName("marker");
        marker.setValue("same");
        node.setInputs(new ArrayList<>(List.of(marker)));
        BpmnIntermediateModel model = new BpmnIntermediateModel();
        model.setNodes(new ArrayList<>(List.of(node)));
        return model;
    }

    private static BpmnModelInstance sourceWith(String description, String collection) {
        BpmnModelInstance source = Bpmn.createExecutableProcess("P").startEvent().userTask(TASK_ID).multiInstance().parallel().multiInstanceDone().endEvent().done();
        DomElement task = source.getModelElementById(TASK_ID).getDomElement();
        task.setAttribute(CUSTOM_NS, "nodeDescription", description);
        source.getModelElementsByType(MultiInstanceLoopCharacteristics.class).iterator().next()
                .getDomElement().setAttribute(ACTIVITI_NS, "collection", collection);
        return source;
    }

    private static BpmnModelInstance renderWith(String description, String collection) {
        BpmnModelInstance rendered = Bpmn.createExecutableProcess("P").startEvent().userTask(TASK_ID).multiInstance().parallel().multiInstanceDone().endEvent().done();
        rendered.getModelElementById(TASK_ID).getDomElement().setAttribute(CUSTOM_NS, "nodeDescription", description);
        rendered.getModelElementsByType(MultiInstanceLoopCharacteristics.class).iterator().next()
                .getDomElement().setAttribute(ACTIVITI_NS, "collection", collection);
        return rendered;
    }

    private static MultiInstanceLoopCharacteristics loopOf(BpmnModelInstance model) {
        return model.getModelElementsByType(MultiInstanceLoopCharacteristics.class).iterator().next();
    }

    @Test
    void aDescriptionEditSurvivesWhenEveryInputIsUnchanged() {
        BpmnIntermediateModel model = modelWith("old description", iteration("items"));
        BpmnReverseRenderSnapshot snapshot = ReverseRenderSnapshotRecorder.record(sourceWith("old description", "items"), model);

        model.getNodes().get(0).setDescription("new description");
        BpmnModelInstance rendered = renderWith("new description", "items");
        new UnmodelledXmlMerger(snapshot, BpmnComponentLibrary.defaultLibrary(), List.of(), CUSTOM_NS).merge(rendered, model);

        assertDoesNotThrow(() -> Bpmn.convertToString(rendered));
        assertEquals("new description", rendered.getModelElementById(TASK_ID).getDomElement().getAttribute(CUSTOM_NS, "nodeDescription"));
    }

    @Test
    void anIterationConfigEditSurvivesWhenEveryInputIsUnchanged() {
        BpmnIntermediateModel model = modelWith("same", iteration("items"));
        BpmnReverseRenderSnapshot snapshot = ReverseRenderSnapshotRecorder.record(sourceWith("same", "items"), model);

        model.getNodes().get(0).setIterationConfig(iteration("other"));
        BpmnModelInstance rendered = renderWith("same", "other");
        new UnmodelledXmlMerger(snapshot, BpmnComponentLibrary.defaultLibrary(), List.of(), CUSTOM_NS).merge(rendered, model);

        assertDoesNotThrow(() -> Bpmn.convertToString(rendered));
        assertEquals("other", loopOf(rendered).getDomElement().getAttribute(ACTIVITI_NS, "collection"));
    }

    @Test
    void aNodeWhoseDescriptionAndIterationConfigAreUnchangedStillGetsItsSourceBack() {
        BpmnIntermediateModel model = modelWith("same", iteration("items"));
        BpmnReverseRenderSnapshot snapshot = ReverseRenderSnapshotRecorder.record(sourceWith("same", "items"), model);

        BpmnModelInstance rendered = renderWith("same", "pipeline-noise");
        new UnmodelledXmlMerger(snapshot, BpmnComponentLibrary.defaultLibrary(), List.of(), CUSTOM_NS).merge(rendered, model);

        assertDoesNotThrow(() -> Bpmn.convertToString(rendered));
        assertEquals("items", loopOf(rendered).getDomElement().getAttribute(ACTIVITI_NS, "collection"));
    }

    private static class OwningNode extends ElementNode {
        OwningNode() {
            super(TASK_ID, TASK_ID, "userTask");
        }

        @Override
        public Collection<String> getManagedXmlAttributes(Collection<String> sourceExtensionElements) {
            return List.of("assignee");
        }
    }

    private static BpmnIntermediateModel modelWithResolvableInput() {
        ElementNodeInput input = new ElementNodeInput();
        input.setName("workItemDescription");
        input.setValue("Product: ${payload.productGuid}");
        input.setRawValue("Product: ${processContext.productGuid}");
        OwningNode node = new OwningNode();
        node.setInputs(new ArrayList<>(List.of(input)));
        BpmnIntermediateModel model = new BpmnIntermediateModel();
        model.setNodes(new ArrayList<>(List.of(node)));
        return model;
    }

    private static UserTask mergeAfterPrepare(String valueAfterPrepare) {
        BpmnIntermediateModel model = modelWithResolvableInput();
        BpmnModelInstance source = Bpmn.createExecutableProcess("P").startEvent().userTask(TASK_ID).endEvent().done();
        source.getModelElementById(TASK_ID).getDomElement().setAttribute(CUSTOM_NS, "assignee", "jdoe");
        BpmnReverseRenderSnapshot snapshot = ReverseRenderSnapshotRecorder.record(source, model);

        model.getNodes().get(0).getInputs().get(0).setValue(valueAfterPrepare);
        BpmnModelInstance rendered = Bpmn.createExecutableProcess("P").startEvent().userTask(TASK_ID).endEvent().done();
        new UnmodelledXmlMerger(snapshot, BpmnComponentLibrary.defaultLibrary(), List.of(), CUSTOM_NS).merge(rendered, model);
        return rendered.getModelElementById(TASK_ID);
    }

    @Test
    void anInputResolvedInPlaceToItsRawFormStillCountsAsUnchanged() {
        UserTask task = mergeAfterPrepare("Product: ${processContext.productGuid}");

        assertEquals("jdoe", task.getDomElement().getAttribute(CUSTOM_NS, "assignee"),
                "prepare resolves an unedited canonical value to its raw form in place; that must not make the node look edited");
    }

    @Test
    void aGenuinelyEditedInputStillCountsAsChanged() {
        UserTask task = mergeAfterPrepare("Product: ${payload.somethingElse}");

        assertNull(task.getDomElement().getAttribute(CUSTOM_NS, "assignee"),
                "an edited node only gets unmodelled content restored, not renderer-owned attributes the edit dropped");
    }
}
