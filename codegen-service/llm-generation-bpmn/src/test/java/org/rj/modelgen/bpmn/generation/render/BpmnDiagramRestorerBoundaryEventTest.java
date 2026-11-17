package org.rj.modelgen.bpmn.generation.render;

import org.camunda.bpm.model.bpmn.Bpmn;
import org.camunda.bpm.model.bpmn.BpmnModelInstance;
import org.camunda.bpm.model.bpmn.instance.SequenceFlow;
import org.camunda.bpm.model.bpmn.instance.bpmndi.BpmnEdge;
import org.camunda.bpm.model.bpmn.instance.bpmndi.BpmnShape;
import org.camunda.bpm.model.bpmn.instance.dc.Bounds;
import org.camunda.bpm.model.bpmn.instance.di.Waypoint;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BpmnDiagramRestorerBoundaryEventTest {

    private static BpmnModelInstance process(String hostId) {
        return Bpmn.createExecutableProcess("P").startEvent("Start").serviceTask(hostId)
                .boundaryEvent("Guard").error("E1").endEvent("Failed")
                .moveToActivity(hostId).endEvent("Done").done();
    }

    private static BpmnModelInstance twoTaskProcess(String hostId) {
        return Bpmn.createExecutableProcess("P").startEvent("Start").serviceTask("A").serviceTask("B").endEvent("Done")
                .moveToActivity(hostId).boundaryEvent("Guard").error("E1").endEvent("Failed").done();
    }

    private static Bounds bounds(BpmnModelInstance model, String id) {
        return model.getModelElementsByType(BpmnShape.class).stream()
                .filter(shape -> id.equals(shape.getBpmnElement().getId()))
                .findFirst().orElseThrow().getBounds();
    }

    private static boolean onBorder(Bounds boundary, Bounds host) {
        double cx = boundary.getX() + boundary.getWidth() / 2;
        double cy = boundary.getY() + boundary.getHeight() / 2;
        boolean withinX = cx >= host.getX() - 1 && cx <= host.getX() + host.getWidth() + 1;
        boolean withinY = cy >= host.getY() - 1 && cy <= host.getY() + host.getHeight() + 1;
        boolean onVerticalEdge = Math.abs(cx - host.getX()) <= 1 || Math.abs(cx - (host.getX() + host.getWidth())) <= 1;
        boolean onHorizontalEdge = Math.abs(cy - host.getY()) <= 1 || Math.abs(cy - (host.getY() + host.getHeight())) <= 1;
        return withinX && withinY && (onVerticalEdge || onHorizontalEdge);
    }

    @Test
    void aBoundaryEventStaysOnItsHostWhenTheHostWasReplacedUnderANewId() {
        BpmnModelInstance source = process("OldHost");
        bounds(source, "OldHost").setX(900);
        bounds(source, "OldHost").setY(700);
        bounds(source, "Guard").setX(940);
        bounds(source, "Guard").setY(760);
        BpmnOriginalCanvas canvas = BpmnOriginalCanvas.capture(source);

        BpmnModelInstance rendered = process("NewHost");
        new BpmnDiagramRestorer().applyIncrementalLayout(rendered, canvas, 1.0);

        assertTrue(onBorder(bounds(rendered, "Guard"), bounds(rendered, "NewHost")),
                "the boundary event must sit on its host's border, not at its old canvas position");
    }

    @Test
    void aBoundaryEventKeepsItsCanvasPositionWhenItsHostIsUnchanged() {
        BpmnModelInstance source = process("Host");
        BpmnOriginalCanvas canvas = BpmnOriginalCanvas.capture(source);
        double x = bounds(source, "Guard").getX();
        double y = bounds(source, "Guard").getY();

        BpmnModelInstance rendered = process("Host");
        new BpmnDiagramRestorer().applyIncrementalLayout(rendered, canvas, 1.0);

        assertEquals(x, bounds(rendered, "Guard").getX(), 0.5);
        assertEquals(y, bounds(rendered, "Guard").getY(), 0.5);
    }

    @Test
    void aBoundaryEventMovedToAnotherExistingTaskIsPlacedOnTheNewTask() {
        BpmnModelInstance source = twoTaskProcess("A");
        BpmnOriginalCanvas canvas = BpmnOriginalCanvas.capture(source);

        BpmnModelInstance rendered = twoTaskProcess("B");
        new BpmnDiagramRestorer().applyIncrementalLayout(rendered, canvas, 1.0);

        Bounds guard = bounds(rendered, "Guard");
        assertTrue(onBorder(guard, bounds(rendered, "B")), "the boundary event must follow the task it is now attached to");

        BpmnEdge outgoing = rendered.getModelElementsByType(BpmnEdge.class).stream()
                .filter(edge -> "Guard".equals(((SequenceFlow) edge.getBpmnElement()).getSource().getId()))
                .findFirst().orElseThrow();
        Waypoint start = outgoing.getWaypoints().iterator().next();
        assertTrue(start.getX() >= guard.getX() - 1 && start.getX() <= guard.getX() + guard.getWidth() + 1
                        && start.getY() >= guard.getY() - 1 && start.getY() <= guard.getY() + guard.getHeight() + 1,
                "the flow leaving the moved boundary event must start at its new position");
    }
}
