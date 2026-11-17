package org.rj.modelgen.bpmn.intrep.model.snapshot;

import org.camunda.bpm.model.bpmn.Bpmn;
import org.camunda.bpm.model.bpmn.BpmnModelInstance;
import org.camunda.bpm.model.bpmn.instance.BoundaryEvent;
import org.camunda.bpm.model.bpmn.instance.ServiceTask;
import org.junit.jupiter.api.Test;
import org.rj.modelgen.bpmn.component.BpmnComponentLibrary;
import org.rj.modelgen.bpmn.intrep.model.BoundaryEventAttachment;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.bpmn.intrep.model.ElementNode;
import org.rj.modelgen.bpmn.intrep.model.ElementNodeInput;
import org.rj.modelgen.bpmn.intrep.model.rendering.boundaryevents.BoundaryEventType;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class UnmodelledXmlMergerRenameTest {

    private static final String SERVICE_TASK_ID = "ServiceTask_1";
    private static final String BOUNDARY_EVENT_ID = "Timer_1";

    private static BpmnModelInstance serviceTaskNamed(String name) {
        BpmnModelInstance model = Bpmn.createExecutableProcess("P").startEvent().serviceTask(SERVICE_TASK_ID).name(name).endEvent().done();
        return model;
    }

    private static BpmnIntermediateModel modelWithServiceTask(String name) {
        ElementNode node = new ElementNode(SERVICE_TASK_ID, name, "serviceTask");
        ElementNodeInput marker = new ElementNodeInput();
        marker.setName("marker");
        marker.setValue("same");
        node.setInputs(new ArrayList<>(List.of(marker)));

        BpmnIntermediateModel bpmnModel = new BpmnIntermediateModel();
        bpmnModel.setNodes(new ArrayList<>(List.of(node)));
        return bpmnModel;
    }

    @Test
    void aRenameWithNoOtherInputChangeIsNotRevertedToTheOriginalName() {
        BpmnIntermediateModel model = modelWithServiceTask("Prepare batch");
        BpmnModelInstance original = serviceTaskNamed("Prepare batch");
        BpmnReverseRenderSnapshot snapshot = ReverseRenderSnapshotRecorder.record(original, model);

        model.getNodes().get(0).setName("Prepare batch (updated)");
        BpmnModelInstance rendered = serviceTaskNamed("Prepare batch (updated)");

        new UnmodelledXmlMerger(snapshot, BpmnComponentLibrary.defaultLibrary()).merge(rendered, model);

        ServiceTask task = rendered.getModelElementById(SERVICE_TASK_ID);
        assertEquals("Prepare batch (updated)", task.getName(), "the rename must survive the merge, not be reverted to the source name");
    }

    private static BpmnModelInstance serviceTaskWithTimerNamed(String eventName) {
        return Bpmn.createExecutableProcess("P").startEvent().serviceTask(SERVICE_TASK_ID).endEvent()
                .moveToActivity(SERVICE_TASK_ID).boundaryEvent(BOUNDARY_EVENT_ID).name(eventName).timerWithDuration("PT1H").endEvent()
                .done();
    }

    private static BpmnIntermediateModel modelWithTimer(String eventName) {
        BpmnIntermediateModel model = modelWithServiceTask("Prepare batch");
        ElementNodeInput duration = new ElementNodeInput();
        duration.setName("timeDuration");
        duration.setValue("PT1H");
        BoundaryEventAttachment event = new BoundaryEventAttachment();
        event.setId(BOUNDARY_EVENT_ID);
        event.setName(eventName);
        event.setEventType(BoundaryEventType.TIMER.getTypeConstant());
        event.setInputs(new ArrayList<>(List.of(duration)));
        model.getNodes().get(0).setEvents(new ArrayList<>(List.of(event)));
        return model;
    }

    @Test
    void aBoundaryEventRenameWithNoOtherInputChangeIsNotRevertedToTheOriginalName() {
        BpmnIntermediateModel model = modelWithTimer("Timed out");
        BpmnReverseRenderSnapshot snapshot = ReverseRenderSnapshotRecorder.record(serviceTaskWithTimerNamed("Timed out"), model);

        model.getNodes().get(0).getEvents().get(0).setName("Took too long");
        BpmnModelInstance rendered = serviceTaskWithTimerNamed("Took too long");

        new UnmodelledXmlMerger(snapshot, BpmnComponentLibrary.defaultLibrary()).merge(rendered, model);

        BoundaryEvent event = rendered.getModelElementById(BOUNDARY_EVENT_ID);
        assertEquals("Took too long", event.getName());
    }

    @Test
    void anUnchangedNameIsStillRestoredFromSourceWhenTheRenderedNameIsMissing() {
        BpmnIntermediateModel model = modelWithServiceTask("Prepare batch");
        BpmnModelInstance original = serviceTaskNamed("Prepare batch");
        BpmnReverseRenderSnapshot snapshot = ReverseRenderSnapshotRecorder.record(original, model);

        BpmnModelInstance rendered = Bpmn.createExecutableProcess("P").startEvent().serviceTask(SERVICE_TASK_ID).endEvent().done();

        new UnmodelledXmlMerger(snapshot, BpmnComponentLibrary.defaultLibrary()).merge(rendered, model);

        ServiceTask task = rendered.getModelElementById(SERVICE_TASK_ID);
        assertEquals("Prepare batch", task.getName());
    }
}
