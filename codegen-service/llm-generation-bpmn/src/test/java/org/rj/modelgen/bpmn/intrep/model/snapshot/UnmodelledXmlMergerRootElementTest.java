package org.rj.modelgen.bpmn.intrep.model.snapshot;

import org.camunda.bpm.model.bpmn.Bpmn;
import org.camunda.bpm.model.bpmn.BpmnModelInstance;
import org.camunda.bpm.model.bpmn.instance.BoundaryEvent;
import org.camunda.bpm.model.bpmn.instance.Escalation;
import org.camunda.bpm.model.bpmn.instance.EscalationEventDefinition;
import org.camunda.bpm.model.bpmn.instance.Error;
import org.camunda.bpm.model.bpmn.instance.Signal;
import org.camunda.bpm.model.bpmn.instance.SignalEventDefinition;
import org.junit.jupiter.api.Test;
import org.rj.modelgen.bpmn.component.BpmnComponentLibrary;
import org.rj.modelgen.bpmn.intrep.model.BoundaryEventAttachment;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.bpmn.intrep.model.ElementConnection;
import org.rj.modelgen.bpmn.intrep.model.ElementNode;
import org.rj.modelgen.bpmn.intrep.model.ElementNodeInput;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class UnmodelledXmlMergerRootElementTest {

    private static final String TASK_ID = "UserTask_1";

    private static BpmnIntermediateModel modelWithBoundaryEvent(String eventType) {
        ElementNodeInput marker = new ElementNodeInput();
        marker.setName("marker");
        marker.setValue("before");
        ElementNode node = new ElementNode(TASK_ID, TASK_ID, "userTask");
        node.setInputs(new ArrayList<>(List.of(marker)));
        BoundaryEventAttachment event = new BoundaryEventAttachment();
        event.setId("Boundary_1");
        event.setEventType(eventType);
        event.setConnectedTo(new ArrayList<>(List.of(new ElementConnection("End_2", null))));
        node.setEvents(new ArrayList<>(List.of(event)));
        BpmnIntermediateModel model = new BpmnIntermediateModel();
        model.setNodes(new ArrayList<>(List.of(node)));
        return model;
    }

    private static BpmnModelInstance renderWithoutEventDefinition() {
        return Bpmn.createExecutableProcess("P").startEvent().userTask(TASK_ID)
                .boundaryEvent("Boundary_1").endEvent("End_2").moveToActivity(TASK_ID).endEvent("End_1").done();
    }

    private static void merge(BpmnModelInstance source, BpmnModelInstance rendered, String eventType) {
        BpmnIntermediateModel model = modelWithBoundaryEvent(eventType);
        BpmnReverseRenderSnapshot snapshot = ReverseRenderSnapshotRecorder.record(source, model);
        model.getNodes().get(0).getInputs().get(0).setValue("after");
        new UnmodelledXmlMerger(snapshot, BpmnComponentLibrary.defaultLibrary()).merge(rendered, model);
    }

    private static BpmnModelInstance serialisedAndReparsed(BpmnModelInstance model) {
        String xml = assertDoesNotThrow(() -> Bpmn.convertToString(model), "the merged model must satisfy the BPMN schema");
        return Bpmn.readModelFromStream(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void aSignalRootElementSurvivesSoTheBoundaryEventsSignalRefResolves() {
        BpmnModelInstance source = Bpmn.createExecutableProcess("P").startEvent().userTask(TASK_ID)
                .boundaryEvent("Boundary_1").signal("approved").endEvent("End_2").moveToActivity(TASK_ID).endEvent("End_1").done();
        BpmnModelInstance rendered = renderWithoutEventDefinition();

        merge(source, rendered, "signalBoundaryEvent");

        BpmnModelInstance output = serialisedAndReparsed(rendered);
        assertEquals(1, output.getModelElementsByType(Signal.class).size(), "the <signal> root the boundary event refers to must not be dropped");
        BoundaryEvent boundary = output.getModelElementById("Boundary_1");
        SignalEventDefinition definition = (SignalEventDefinition) boundary.getEventDefinitions().iterator().next();
        assertNotNull(definition.getSignal(), "signalRef must resolve to a root element");
        assertEquals("approved", definition.getSignal().getName());
    }

    @Test
    void anEscalationRootElementSurvivesSoTheBoundaryEventsEscalationRefResolves() {
        BpmnModelInstance source = Bpmn.createExecutableProcess("P").startEvent().userTask(TASK_ID)
                .boundaryEvent("Boundary_1").escalation("E1").endEvent("End_2").moveToActivity(TASK_ID).endEvent("End_1").done();
        BpmnModelInstance rendered = renderWithoutEventDefinition();

        merge(source, rendered, "escalationBoundaryEvent");

        BpmnModelInstance output = serialisedAndReparsed(rendered);
        assertEquals(1, output.getModelElementsByType(Escalation.class).size());
        BoundaryEvent boundary = output.getModelElementById("Boundary_1");
        EscalationEventDefinition definition = (EscalationEventDefinition) boundary.getEventDefinitions().iterator().next();
        assertNotNull(definition.getEscalation(), "escalationRef must resolve to a root element");
    }

    @Test
    void aRootElementAlreadyPresentUnderTheSameIdIsNotRestoredAgain() {
        BpmnModelInstance source = Bpmn.createExecutableProcess("P").startEvent().userTask(TASK_ID)
                .boundaryEvent("Boundary_1").signal("approved").endEvent("End_2").moveToActivity(TASK_ID).endEvent("End_1").done();
        BpmnModelInstance rendered = serialisedAndReparsed(source);

        merge(source, rendered, "signalBoundaryEvent");

        assertEquals(1, serialisedAndReparsed(rendered).getModelElementsByType(Signal.class).size());
    }

    @Test
    void anErrorRootTheRendererRegeneratesIsNotRestoredAlongsideIt() {
        BpmnModelInstance source = Bpmn.createExecutableProcess("P").startEvent().userTask(TASK_ID)
                .boundaryEvent("Boundary_1").error("E1").endEvent("End_2").moveToActivity(TASK_ID).endEvent("End_1").done();
        BpmnModelInstance rendered = Bpmn.createExecutableProcess("P").startEvent().userTask(TASK_ID)
                .boundaryEvent("Boundary_1").error("E1").endEvent("End_2").moveToActivity(TASK_ID).endEvent("End_1").done();

        merge(source, rendered, "errorBoundaryEvent");

        assertEquals(1, serialisedAndReparsed(rendered).getModelElementsByType(Error.class).size(),
                "error roots are written by the renderer itself, so restoring the source copy too would duplicate it");
    }
}
