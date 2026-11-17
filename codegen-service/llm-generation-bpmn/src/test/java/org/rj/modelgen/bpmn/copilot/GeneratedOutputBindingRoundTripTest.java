package org.rj.modelgen.bpmn.copilot;

import org.camunda.bpm.model.bpmn.instance.ScriptTask;
import org.junit.jupiter.api.Test;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.bpmn.intrep.model.ElementConnection;
import org.rj.modelgen.bpmn.intrep.model.ElementNode;
import org.rj.modelgen.bpmn.models.generation.multilevel.data.ImpactAnalysisResult;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GeneratedOutputBindingRoundTripTest {

    private static final String RENAME_SOURCE = """
            <?xml version="1.0" encoding="UTF-8"?>
            <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL" xmlns:ex="http://default.com/example" id="defs" targetNamespace="http://example.com">
              <bpmn:process id="P" isExecutable="true">
                <bpmn:startEvent id="Start"><bpmn:outgoing>F0</bpmn:outgoing></bpmn:startEvent>
                <bpmn:sequenceFlow id="F0" sourceRef="Start" targetRef="Call"/>
                <bpmn:serviceTask id="Call" name="Call" ex:outputVariable="response"><bpmn:incoming>F0</bpmn:incoming><bpmn:outgoing>F1</bpmn:outgoing></bpmn:serviceTask>
                <bpmn:sequenceFlow id="F1" sourceRef="Call" targetRef="Check"/>
                <bpmn:scriptTask id="Check" name="Check" scriptFormat="groovy"><bpmn:incoming>F1</bpmn:incoming><bpmn:outgoing>F2</bpmn:outgoing><bpmn:script>payload.ok = response.statusLine.statusCode == 200</bpmn:script></bpmn:scriptTask>
                <bpmn:sequenceFlow id="F2" sourceRef="Check" targetRef="End"/>
                <bpmn:endEvent id="End"><bpmn:incoming>F2</bpmn:incoming></bpmn:endEvent>
              </bpmn:process>
            </bpmn:definitions>
            """;

    private static final String INSERT_SOURCE = """
            <?xml version="1.0" encoding="UTF-8"?>
            <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL" id="defs" targetNamespace="http://example.com">
              <bpmn:process id="P" isExecutable="true">
                <bpmn:startEvent id="Start"><bpmn:outgoing>F0</bpmn:outgoing></bpmn:startEvent>
                <bpmn:sequenceFlow id="F0" sourceRef="Start" targetRef="Copy"/>
                <bpmn:scriptTask id="Copy" name="Copy reason" scriptFormat="groovy"><bpmn:incoming>F0</bpmn:incoming><bpmn:outgoing>F1</bpmn:outgoing><bpmn:script>payload.out = payload.reasonCode</bpmn:script></bpmn:scriptTask>
                <bpmn:sequenceFlow id="F1" sourceRef="Copy" targetRef="End"/>
                <bpmn:endEvent id="End"><bpmn:incoming>F1</bpmn:incoming></bpmn:endEvent>
              </bpmn:process>
            </bpmn:definitions>
            """;

    private static ElementNode node(BpmnIntermediateModel model, String id) {
        return model.getNodes().stream().filter(n -> id.equals(n.getId())).findFirst().orElseThrow();
    }

    @Test
    void anUntouchedReadOfAGeneratedOutputFollowsItsRenamedOutputVariable() {
        BpmnIntermediateModel reverseRendered = CopilotPipeline.reverseRender(RENAME_SOURCE);
        String answer = CopilotPipeline.echo(reverseRendered, model -> node(model, "Call").findInput("outputVariable").orElseThrow().setValue("result"), "Call");

        var outcome = CopilotPipeline.run(RENAME_SOURCE, answer, new ImpactAnalysisResult(List.of("Call"), false, List.of(), "rename the output"), Set.of());

        ScriptTask check = outcome.rendered().getModelElementById("Check");
        assertEquals("payload.ok = result.statusLine.statusCode == 200", check.getScript().getTextContent(), outcome.xml());
    }

    @Test
    void anUntouchedPayloadReadIsNotReboundToAnOutputOfANewlyInsertedProducer() {
        BpmnIntermediateModel reverseRendered = CopilotPipeline.reverseRender(INSERT_SOURCE);
        String answer = CopilotPipeline.echo(reverseRendered, model -> {
            ElementNode review = new ElementNode("Review", "Review", "userTask");
            review.setConnectedTo(new ArrayList<>(List.of(new ElementConnection("Copy", null))));
            node(model, "Start").setConnectedTo(new ArrayList<>(List.of(new ElementConnection("Review", null))));
            model.getNodes().add(review);
        }, "Start", "Review");

        var outcome = CopilotPipeline.run(INSERT_SOURCE, answer, new ImpactAnalysisResult(List.of("Start"), true, List.of(), "add a review"), Set.of());

        ScriptTask copy = outcome.rendered().getModelElementById("Copy");
        assertEquals("payload.out = payload.reasonCode", copy.getScript().getTextContent(), outcome.xml());
    }
}
