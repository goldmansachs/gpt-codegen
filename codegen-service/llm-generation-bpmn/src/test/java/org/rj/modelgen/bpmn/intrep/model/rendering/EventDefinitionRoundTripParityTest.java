package org.rj.modelgen.bpmn.intrep.model.rendering;

import org.camunda.bpm.model.bpmn.Bpmn;
import org.camunda.bpm.model.bpmn.BpmnModelInstance;
import org.camunda.bpm.model.bpmn.impl.BpmnModelConstants;
import org.camunda.bpm.model.bpmn.instance.BoundaryEvent;
import org.camunda.bpm.model.bpmn.instance.ConditionalEventDefinition;
import org.camunda.bpm.model.bpmn.instance.IntermediateCatchEvent;
import org.camunda.bpm.model.bpmn.instance.StartEvent;
import org.camunda.bpm.model.bpmn.instance.TimerEventDefinition;
import org.junit.jupiter.api.Test;
import org.rj.modelgen.bpmn.intrep.model.ElementNodeInput;
import org.rj.modelgen.bpmn.intrep.model.rendering.boundaryevents.TimerBoundaryEventNode;
import org.rj.modelgen.bpmn.intrep.model.rendering.catchevents.ConditionalIntermediateCatchEventNode;
import org.rj.modelgen.bpmn.intrep.model.rendering.startevents.ConditionalStartEventNode;
import org.rj.modelgen.bpmn.intrep.model.rendering.startevents.TimerStartEventNode;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class EventDefinitionRoundTripParityTest {

    private static final String NS = "http://example.com/bpmn";

    private static ElementNodeInput input(String name, String value) {
        ElementNodeInput i = new ElementNodeInput();
        i.setName(name);
        i.setValue(value);
        return i;
    }

    @Test
    void timerStartEventPreservesEventDefinitionIdAndMarksDurationAsFormalExpression() {
        TimerStartEventNode node = new TimerStartEventNode("Start_1", "Start");
        node.setInputs(List.of(input("timeDuration", "PT1H"), input("eventDefinitionId", "TimerEventDefinition_existing")));

        BpmnModelInstance model = node.render(Bpmn.createExecutableProcess("P").startEvent("Start_1"), null, NS);
        StartEvent startEvent = model.getModelElementById("Start_1");
        TimerEventDefinition timerDef = (TimerEventDefinition) startEvent.getEventDefinitions().iterator().next();

        assertEquals("TimerEventDefinition_existing", timerDef.getId(),
                "the authored event-definition id must survive render, or an unrelated edit elsewhere spuriously reassigns it");
        assertEquals("bpmn:tFormalExpression", timerDef.getTimeDuration().getDomElement().getAttribute(BpmnModelConstants.XSI_NS, "type"));
    }

    @Test
    void timerBoundaryEventRendersTimerCycle() {
        TimerBoundaryEventNode node = new TimerBoundaryEventNode("Boundary_1", "Retry");
        node.setInputs(List.of(input("timerCycle", "R5/PT1M")));

        var builder = Bpmn.createExecutableProcess("P").startEvent().userTask("Task_1");
        BpmnModelInstance model = node.render(builder, null, NS);
        BoundaryEvent boundaryEvent = model.getModelElementById("Boundary_1");
        TimerEventDefinition timerDef = (TimerEventDefinition) boundaryEvent.getEventDefinitions().iterator().next();

        assertEquals("R5/PT1M", timerDef.getTimeCycle().getRawTextContent(),
                "reverse render emits timerCycle for a boundary event's retry config, so forward render must produce it too");
    }

    @Test
    void conditionalStartEventMarksConditionAsFormalExpression() {
        ConditionalStartEventNode node = new ConditionalStartEventNode("Start_1", "Start");
        node.setInputs(List.of(input("conditionExpression", "${payload.ready}")));

        BpmnModelInstance model = node.render(Bpmn.createExecutableProcess("P").startEvent("Start_1"), null, NS);
        StartEvent startEvent = model.getModelElementById("Start_1");
        ConditionalEventDefinition condDef = (ConditionalEventDefinition) startEvent.getEventDefinitions().iterator().next();

        assertEquals("bpmn:tFormalExpression", condDef.getCondition().getDomElement().getAttribute(BpmnModelConstants.XSI_NS, "type"));
    }

    @Test
    void conditionalIntermediateCatchEventMarksConditionAsFormalExpression() {
        ConditionalIntermediateCatchEventNode node = new ConditionalIntermediateCatchEventNode("Catch_1", "Catch");
        node.setInputs(List.of(input("conditionExpression", "${payload.ready}")));

        BpmnModelInstance model = node.render(Bpmn.createExecutableProcess("P").startEvent(), null, NS);
        IntermediateCatchEvent catchEvent = model.getModelElementById("Catch_1");
        ConditionalEventDefinition condDef = (ConditionalEventDefinition) catchEvent.getEventDefinitions().iterator().next();

        assertEquals("bpmn:tFormalExpression", condDef.getCondition().getDomElement().getAttribute(BpmnModelConstants.XSI_NS, "type"));
    }
}
