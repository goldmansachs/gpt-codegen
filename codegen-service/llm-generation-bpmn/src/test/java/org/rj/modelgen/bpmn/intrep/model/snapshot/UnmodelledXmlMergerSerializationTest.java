package org.rj.modelgen.bpmn.intrep.model.snapshot;

import org.camunda.bpm.model.bpmn.Bpmn;
import org.camunda.bpm.model.bpmn.impl.BpmnModelConstants;
import org.camunda.bpm.model.bpmn.BpmnModelInstance;
import org.camunda.bpm.model.bpmn.instance.PotentialOwner;
import org.camunda.bpm.model.bpmn.instance.UserTask;
import org.camunda.bpm.model.xml.instance.DomElement;
import org.junit.jupiter.api.Test;
import org.rj.modelgen.bpmn.component.BpmnComponentLibrary;
import org.rj.modelgen.bpmn.intrep.model.BoundaryEventAttachment;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.bpmn.intrep.model.ElementConnection;
import org.rj.modelgen.bpmn.intrep.model.ElementNode;
import org.rj.modelgen.bpmn.intrep.model.ElementNodeInput;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UnmodelledXmlMergerSerializationTest {

    private static final String TASK_ID = "UserTask_1";

    private static BpmnIntermediateModel modelWithUserTask(String markerValue) {
        ElementNode node = new ElementNode(TASK_ID, TASK_ID, "userTask");
        ElementNodeInput marker = new ElementNodeInput();
        marker.setName("marker");
        marker.setValue(markerValue);
        node.setInputs(new ArrayList<>(List.of(marker)));
        BpmnIntermediateModel model = new BpmnIntermediateModel();
        model.setNodes(new ArrayList<>(List.of(node)));
        return model;
    }

    private static void addStandardLoopCharacteristics(BpmnModelInstance source) {
        DomElement task = source.getModelElementById(TASK_ID).getDomElement();
        task.appendChild(task.getDocument().createElement(BpmnModelConstants.BPMN20_NS, "standardLoopCharacteristics"));
    }

    private static BpmnModelInstance freshRender() {
        return Bpmn.createExecutableProcess("P").startEvent().userTask(TASK_ID).endEvent().done();
    }

    private static BpmnModelInstance mergeAndSerialize(BpmnModelInstance source, BpmnIntermediateModel model, boolean touch) {
        BpmnReverseRenderSnapshot snapshot = ReverseRenderSnapshotRecorder.record(source, model);
        if (touch) model.getNodes().get(0).getInputs().get(0).setValue("after");
        BpmnModelInstance rendered = freshRender();
        new UnmodelledXmlMerger(snapshot, BpmnComponentLibrary.defaultLibrary()).merge(rendered, model);
        assertDoesNotThrow(() -> Bpmn.convertToString(rendered), "the merged model must satisfy the BPMN schema");
        return rendered;
    }

    private static List<String> childNames(BpmnModelInstance model, String elementId) {
        return model.getModelElementById(elementId).getDomElement().getChildElements().stream().map(DomElement::getLocalName).toList();
    }

    private static void assertRestoredAfterFlowRefs(List<String> names, String restored) {
        int restoredAt = names.indexOf(restored);
        assertTrue(restoredAt >= 0, restored + " must be restored: " + names);
        assertTrue(restoredAt > names.lastIndexOf("outgoing") && restoredAt > names.lastIndexOf("incoming"),
                restored + " must follow incoming/outgoing: " + names);
    }

    @Test
    void standardLoopCharacteristicsSurvivesInSchemaOrderOnATouchedNode() {
        BpmnModelInstance source = freshRender();
        addStandardLoopCharacteristics(source);

        BpmnModelInstance rendered = mergeAndSerialize(source, modelWithUserTask("before"), true);

        assertRestoredAfterFlowRefs(childNames(rendered, TASK_ID), "standardLoopCharacteristics");
    }

    @Test
    void standardLoopCharacteristicsSurvivesInSchemaOrderOnAnUntouchedNode() {
        BpmnModelInstance source = freshRender();
        addStandardLoopCharacteristics(source);

        BpmnModelInstance rendered = mergeAndSerialize(source, modelWithUserTask("before"), false);

        assertRestoredAfterFlowRefs(childNames(rendered, TASK_ID), "standardLoopCharacteristics");
    }

    @Test
    void multiInstanceLoopCharacteristicsSurvivesInSchemaOrderWhenTheRenderHasNone() {
        BpmnModelInstance source = Bpmn.createExecutableProcess("P").startEvent().userTask(TASK_ID).multiInstance().parallel().multiInstanceDone().endEvent().done();

        BpmnModelInstance rendered = mergeAndSerialize(source, modelWithUserTask("before"), false);

        assertRestoredAfterFlowRefs(childNames(rendered, TASK_ID), "multiInstanceLoopCharacteristics");
    }

    @Test
    void potentialOwnerSurvivesInSchemaOrder() {
        BpmnModelInstance source = freshRender();
        UserTask task = source.getModelElementById(TASK_ID);
        task.getResourceRoles().add(source.newInstance(PotentialOwner.class));

        BpmnModelInstance rendered = mergeAndSerialize(source, modelWithUserTask("before"), true);

        assertRestoredAfterFlowRefs(childNames(rendered, TASK_ID), "potentialOwner");
    }

    @Test
    void categoryValueRefStaysBeforeIncomingAndOutgoing() {
        BpmnModelInstance source = freshRender();
        DomElement task = source.getModelElementById(TASK_ID).getDomElement();
        DomElement categoryValueRef = task.getDocument().createElement(BpmnModelConstants.BPMN20_NS, "categoryValueRef");
        categoryValueRef.setTextContent("CategoryValue_1");
        task.insertChildElementAfter(categoryValueRef, null);

        BpmnModelInstance rendered = mergeAndSerialize(source, modelWithUserTask("before"), true);

        List<String> names = childNames(rendered, TASK_ID);
        assertTrue(names.contains("categoryValueRef"), "categoryValueRef must be restored: " + names);
        assertTrue(names.indexOf("categoryValueRef") < names.indexOf("incoming"), "categoryValueRef must precede incoming: " + names);
    }

    @Test
    void signalBoundaryEventKeepsItsEventDefinitionAfterOutgoing() {
        BpmnModelInstance source = Bpmn.createExecutableProcess("P").startEvent().userTask(TASK_ID)
                .boundaryEvent("Boundary_1").signal("approved").endEvent("End_2").moveToActivity(TASK_ID).endEvent("End_1").done();
        BpmnIntermediateModel model = modelWithUserTask("before");
        BoundaryEventAttachment event = new BoundaryEventAttachment();
        event.setId("Boundary_1");
        event.setEventType("signalBoundaryEvent");
        event.setConnectedTo(new ArrayList<>(List.of(new ElementConnection("End_2", null))));
        model.getNodes().get(0).setEvents(new ArrayList<>(List.of(event)));
        BpmnReverseRenderSnapshot snapshot = ReverseRenderSnapshotRecorder.record(source, model);

        BpmnModelInstance rendered = Bpmn.createExecutableProcess("P").startEvent().userTask(TASK_ID)
                .boundaryEvent("Boundary_1").endEvent("End_2").moveToActivity(TASK_ID).endEvent("End_1").done();
        new UnmodelledXmlMerger(snapshot, BpmnComponentLibrary.defaultLibrary()).merge(rendered, model);

        assertDoesNotThrow(() -> Bpmn.convertToString(rendered), "the merged model must satisfy the BPMN schema");
        assertRestoredAfterFlowRefs(childNames(rendered, "Boundary_1"), "signalEventDefinition");
    }
}
