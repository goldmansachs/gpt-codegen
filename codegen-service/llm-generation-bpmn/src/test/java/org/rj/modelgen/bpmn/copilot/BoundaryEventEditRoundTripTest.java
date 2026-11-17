package org.rj.modelgen.bpmn.copilot;

import org.camunda.bpm.model.bpmn.instance.BoundaryEvent;
import org.junit.jupiter.api.Test;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.bpmn.intrep.model.ElementNode;
import org.rj.modelgen.bpmn.models.generation.multilevel.data.ImpactAnalysisResult;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

// An unchanged-looking boundary event is restored verbatim from source, which must not undo a host move or an interrupting switch.
class BoundaryEventEditRoundTripTest {

    private static final String SOURCE = """
            <?xml version="1.0" encoding="UTF-8"?>
            <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL" id="defs" targetNamespace="http://example.com">
              <bpmn:process id="P" isExecutable="true">
                <bpmn:startEvent id="Start"><bpmn:outgoing>F1</bpmn:outgoing></bpmn:startEvent>
                <bpmn:sequenceFlow id="F1" sourceRef="Start" targetRef="Task"/>
                <bpmn:serviceTask id="Task" name="Work"><bpmn:incoming>F1</bpmn:incoming><bpmn:outgoing>F2</bpmn:outgoing></bpmn:serviceTask>
                <bpmn:sequenceFlow id="F2" sourceRef="Task" targetRef="Task2"/>
                <bpmn:serviceTask id="Task2" name="Work2"><bpmn:incoming>F2</bpmn:incoming><bpmn:outgoing>F4</bpmn:outgoing></bpmn:serviceTask>
                <bpmn:boundaryEvent id="Guard" name="Late" attachedToRef="Task" cancelActivity="false">
                  <bpmn:outgoing>F3</bpmn:outgoing>
                  <bpmn:timerEventDefinition id="TD"><bpmn:timeDuration>PT1H</bpmn:timeDuration></bpmn:timerEventDefinition>
                </bpmn:boundaryEvent>
                <bpmn:sequenceFlow id="F4" sourceRef="Task2" targetRef="Done"/>
                <bpmn:sequenceFlow id="F3" sourceRef="Guard" targetRef="Escalated"/>
                <bpmn:endEvent id="Done"><bpmn:incoming>F4</bpmn:incoming></bpmn:endEvent>
                <bpmn:endEvent id="Escalated" name="Escalated"><bpmn:incoming>F3</bpmn:incoming></bpmn:endEvent>
              </bpmn:process>
            </bpmn:definitions>
            """;

    private static ElementNode node(BpmnIntermediateModel model, String id) {
        return model.getNodes().stream().filter(n -> id.equals(n.getId())).findFirst().orElseThrow();
    }

    @Test
    void aBoundaryEventMovedToAnotherTaskStaysOnTheNewTask() {
        BpmnIntermediateModel reverseRendered = CopilotPipeline.reverseRender(SOURCE);
        String answer = CopilotPipeline.echo(reverseRendered, model -> {
            ElementNode task = node(model, "Task");
            var guard = task.getEvents().get(0);
            task.setEvents(new ArrayList<>());
            node(model, "Task2").setEvents(new ArrayList<>(List.of(guard)));
        }, "Task", "Task2");

        var outcome = CopilotPipeline.run(SOURCE, answer, new ImpactAnalysisResult(List.of("Task", "Task2"), false, List.of(), "move the timer"), Set.of());

        BoundaryEvent guard = outcome.rendered().getModelElementById("Guard");
        assertEquals("Task2", guard.getAttachedTo().getId(), outcome.xml());
    }

    @Test
    void aNonInterruptingBoundaryEventSwitchedToInterruptingStaysInterrupting() {
        BpmnIntermediateModel reverseRendered = CopilotPipeline.reverseRender(SOURCE);
        String answer = CopilotPipeline.echo(reverseRendered, model -> node(model, "Task").getEvents().get(0).setCancelActivity(true), "Task");

        var outcome = CopilotPipeline.run(SOURCE, answer, new ImpactAnalysisResult(List.of("Task"), false, List.of(), "make the timer interrupting"), Set.of());

        BoundaryEvent guard = outcome.rendered().getModelElementById("Guard");
        assertTrue(guard.cancelActivity(), outcome.xml());
    }
}
