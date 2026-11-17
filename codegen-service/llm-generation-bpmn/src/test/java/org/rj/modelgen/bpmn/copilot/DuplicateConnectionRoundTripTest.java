package org.rj.modelgen.bpmn.copilot;

import org.camunda.bpm.model.bpmn.instance.SequenceFlow;
import org.junit.jupiter.api.Test;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.bpmn.intrep.model.ElementConnection;
import org.rj.modelgen.bpmn.intrep.model.ElementNode;
import org.rj.modelgen.bpmn.models.generation.multilevel.data.ImpactAnalysisResult;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

// Render preparation deduplicates the LLM's repeated connections; restoring the existing flow's id first must not defeat that.
class DuplicateConnectionRoundTripTest {

    private static final String SOURCE = """
            <?xml version="1.0" encoding="UTF-8"?>
            <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL" id="defs" targetNamespace="http://example.com">
              <bpmn:process id="P" isExecutable="true">
                <bpmn:startEvent id="Start"><bpmn:outgoing>F1</bpmn:outgoing></bpmn:startEvent>
                <bpmn:sequenceFlow id="F1" sourceRef="Start" targetRef="A"/>
                <bpmn:scriptTask id="A" name="Prepare" scriptFormat="groovy"><bpmn:incoming>F1</bpmn:incoming><bpmn:outgoing>F2</bpmn:outgoing><bpmn:script>payload.a = 1</bpmn:script></bpmn:scriptTask>
                <bpmn:sequenceFlow id="F2" sourceRef="A" targetRef="X"/>
                <bpmn:scriptTask id="X" name="Use" scriptFormat="groovy"><bpmn:incoming>F2</bpmn:incoming><bpmn:outgoing>F3</bpmn:outgoing><bpmn:script>payload.x = 1</bpmn:script></bpmn:scriptTask>
                <bpmn:sequenceFlow id="F3" sourceRef="X" targetRef="End"/>
                <bpmn:endEvent id="End"><bpmn:incoming>F3</bpmn:incoming></bpmn:endEvent>
              </bpmn:process>
            </bpmn:definitions>
            """;

    @Test
    void aConnectionTheLlmRepeatsRendersOnce() {
        BpmnIntermediateModel reverseRendered = CopilotPipeline.reverseRender(SOURCE);
        String answer = CopilotPipeline.echo(reverseRendered, model -> {
            ElementNode a = model.getNodes().stream().filter(n -> "A".equals(n.getId())).findFirst().orElseThrow();
            a.findInput("script").orElseThrow().setValue("setVariable('a', 2, 'Integer')");
            a.setConnectedTo(new ArrayList<>(List.of(new ElementConnection("X", null), new ElementConnection("X", null))));
        }, "A");

        var outcome = CopilotPipeline.run(SOURCE, answer, new ImpactAnalysisResult(List.of("A"), false, List.of(), "change A"), Set.of());

        long flowsAtoX = outcome.rendered().getModelElementsByType(SequenceFlow.class).stream()
                .filter(f -> "A".equals(f.getSource().getId()) && "X".equals(f.getTarget().getId()))
                .count();
        assertEquals(1, flowsAtoX, outcome.xml());
    }
}
