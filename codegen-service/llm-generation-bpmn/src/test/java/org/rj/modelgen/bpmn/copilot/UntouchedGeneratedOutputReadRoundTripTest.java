package org.rj.modelgen.bpmn.copilot;

import org.camunda.bpm.model.bpmn.instance.ConditionalEventDefinition;
import org.camunda.bpm.model.bpmn.instance.ScriptTask;
import org.junit.jupiter.api.Test;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.bpmn.models.generation.multilevel.data.ImpactAnalysisResult;
import org.rj.modelgen.bpmn.models.generation.validation.PayloadVariable;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

// reasonCode is both a starting-payload variable and the userTask's generated output; untouched reads of the payload one must stay so.
class UntouchedGeneratedOutputReadRoundTripTest {

    private static final String SOURCE = """
            <?xml version="1.0" encoding="UTF-8"?>
            <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" id="defs" targetNamespace="http://example.com">
              <bpmn:process id="Proc" isExecutable="true">
                <bpmn:startEvent id="Start"><bpmn:outgoing>F0</bpmn:outgoing></bpmn:startEvent>
                <bpmn:sequenceFlow id="F0" sourceRef="Start" targetRef="Review"/>
                <bpmn:userTask id="Review" name="Review"><bpmn:incoming>F0</bpmn:incoming><bpmn:outgoing>F1</bpmn:outgoing></bpmn:userTask>
                <bpmn:sequenceFlow id="F1" sourceRef="Review" targetRef="Copy"/>
                <bpmn:scriptTask id="Copy" name="Copy reason" scriptFormat="groovy"><bpmn:incoming>F1</bpmn:incoming><bpmn:outgoing>F2</bpmn:outgoing><bpmn:script>payload.out = payload.reasonCode</bpmn:script></bpmn:scriptTask>
                <bpmn:boundaryEvent id="Watch" name="Watch" attachedToRef="Copy" cancelActivity="false">
                  <bpmn:outgoing>F5</bpmn:outgoing>
                  <bpmn:conditionalEventDefinition id="CD"><bpmn:condition xsi:type="bpmn:tFormalExpression">${payload.reasonCode == 'X'}</bpmn:condition></bpmn:conditionalEventDefinition>
                </bpmn:boundaryEvent>
                <bpmn:sequenceFlow id="F5" sourceRef="Watch" targetRef="Flagged"/>
                <bpmn:endEvent id="Flagged" name="Flagged"><bpmn:incoming>F5</bpmn:incoming></bpmn:endEvent>
                <bpmn:sequenceFlow id="F2" sourceRef="Copy" targetRef="Later"/>
                <bpmn:scriptTask id="Later" name="Later" scriptFormat="groovy"><bpmn:incoming>F2</bpmn:incoming><bpmn:outgoing>F3</bpmn:outgoing><bpmn:script>payload.t = 1</bpmn:script></bpmn:scriptTask>
                <bpmn:sequenceFlow id="F3" sourceRef="Later" targetRef="End"/>
                <bpmn:endEvent id="End"><bpmn:incoming>F3</bpmn:incoming></bpmn:endEvent>
              </bpmn:process>
            </bpmn:definitions>
            """;

    private static CopilotPipeline.Outcome renderAfterUnrelatedEdit() {
        BpmnIntermediateModel reverseRendered = CopilotPipeline.reverseRender(SOURCE);
        String answer = CopilotPipeline.echo(reverseRendered, model -> model.getNodes().stream()
                .filter(n -> "Later".equals(n.getId())).findFirst().orElseThrow()
                .findInput("script").orElseThrow().setValue("setVariable('t', 2, 'Integer')"), "Later");
        return CopilotPipeline.run(SOURCE, answer, new ImpactAnalysisResult(List.of("Later"), false, List.of(), "change Later"),
                Set.of(new PayloadVariable("reasonCode", "string")));
    }

    @Test
    void anUntouchedScriptReadingThePayloadVariableRendersUnchanged() {
        var outcome = renderAfterUnrelatedEdit();
        ScriptTask copy = outcome.rendered().getModelElementById("Copy");
        assertEquals("payload.out = payload.reasonCode", copy.getScript().getTextContent(), outcome.xml());
    }

    @Test
    void anUntouchedBoundaryConditionReadingThePayloadVariableRendersUnchanged() {
        var outcome = renderAfterUnrelatedEdit();
        ConditionalEventDefinition definition = outcome.rendered().getModelElementById("CD");
        assertEquals("${payload.reasonCode == 'X'}", definition.getCondition().getTextContent(), outcome.xml());
    }
}
