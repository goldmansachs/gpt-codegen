package org.rj.modelgen.bpmn.copilot;

import org.junit.jupiter.api.Test;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.bpmn.intrep.model.ElementNode;
import org.rj.modelgen.bpmn.models.generation.multilevel.data.ImpactAnalysisResult;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

// The LLM replaces two consecutive affected nodes with one new node without listing them in removeNodeIds.
class ReplacedNodeChainRoundTripTest {

    private static final String SOURCE = """
            <?xml version="1.0" encoding="UTF-8"?>
            <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL" id="defs" targetNamespace="http://example.com">
              <bpmn:process id="Proc" isExecutable="true">
                <bpmn:startEvent id="Start"><bpmn:outgoing>F0</bpmn:outgoing></bpmn:startEvent>
                <bpmn:sequenceFlow id="F0" sourceRef="Start" targetRef="P"/>
                <bpmn:scriptTask id="P" name="Load" scriptFormat="groovy"><bpmn:incoming>F0</bpmn:incoming><bpmn:outgoing>F1</bpmn:outgoing><bpmn:script>payload.p = 1</bpmn:script></bpmn:scriptTask>
                <bpmn:sequenceFlow id="F1" sourceRef="P" targetRef="A"/>
                <bpmn:scriptTask id="A" name="Step A" scriptFormat="groovy"><bpmn:incoming>F1</bpmn:incoming><bpmn:outgoing>F2</bpmn:outgoing><bpmn:script>payload.a = 1</bpmn:script></bpmn:scriptTask>
                <bpmn:sequenceFlow id="F2" sourceRef="A" targetRef="B"/>
                <bpmn:scriptTask id="B" name="Step B" scriptFormat="groovy"><bpmn:incoming>F2</bpmn:incoming><bpmn:outgoing>F3</bpmn:outgoing><bpmn:script>payload.b = 1</bpmn:script></bpmn:scriptTask>
                <bpmn:sequenceFlow id="F3" sourceRef="B" targetRef="D"/>
                <bpmn:endEvent id="D"><bpmn:incoming>F3</bpmn:incoming></bpmn:endEvent>
              </bpmn:process>
            </bpmn:definitions>
            """;

    private static final String ANSWER = """
            {"nodes":[
              {"id":"P","name":"Load","elementType":"scriptTask","connectedTo":[{"targetNode":"C"}],
               "inputs":[{"name":"script","value":"setVariable('p', 1, 'Integer')","variableSource":"SCRIPT"}]},
              {"id":"C","name":"Combined step","elementType":"scriptTask","connectedTo":[{"targetNode":"D"}],
               "inputs":[{"name":"script","value":"setVariable('c', 1, 'Integer')","variableSource":"SCRIPT"}]}
            ]}
            """;

    private static Set<String> unreachable(BpmnIntermediateModel model) {
        Set<String> targeted = new HashSet<>();
        model.getNodes().forEach(n -> { if (n.getConnectedTo() != null) n.getConnectedTo().forEach(c -> targeted.add(c.getTargetNode())); });
        Set<String> orphans = new HashSet<>();
        for (ElementNode n : model.getNodes()) {
            if (!targeted.contains(n.getId()) && !"startEvent".equals(n.getElementType()) && !"processConfig".equals(n.getElementType())) orphans.add(n.getId());
        }
        return orphans;
    }

    private static CopilotPipeline.Outcome run() {
        return CopilotPipeline.run(SOURCE, ANSWER, new ImpactAnalysisResult(List.of("P", "A", "B"), true, List.of(), "merge A and B into one step"), Set.of());
    }

    @Test
    void theMergeLeavesNeitherReplacedNodeAsAnOrphan() {
        var outcome = run();
        assertEquals(Set.of(), unreachable(outcome.merged()), "merged model: " + outcome.merged().serialize()
                + "\nvalidation of merged model: " + outcome.mergedValidation());
    }

    // What renders if validation retries run out and the pipeline carries on to rendering.
    @Test
    void theRenderDropsTheReplacedNodesAndKeepsTheEndEvent() {
        var outcome = run();
        assertNull(outcome.rendered().getModelElementById("A"), outcome.xml());
        assertNull(outcome.rendered().getModelElementById("B"), outcome.xml());
        assertNotNull(outcome.rendered().getModelElementById("D"), "the end event must survive: " + outcome.xml());
        assertTrue(outcome.xml().contains("sourceRef=\"C\" targetRef=\"D\""), outcome.xml());
    }

    private static final String SOURCE_WITH_LOOP = SOURCE.replace(
            "<bpmn:sequenceFlow id=\"F3\" sourceRef=\"B\" targetRef=\"D\"/>",
            "<bpmn:sequenceFlow id=\"F3\" sourceRef=\"B\" targetRef=\"D\"/><bpmn:sequenceFlow id=\"F4\" sourceRef=\"B\" targetRef=\"A\"/>");

    @Test
    void replacedNodesThatFormALoopAreDroppedTogether() {
        var outcome = CopilotPipeline.run(SOURCE_WITH_LOOP, ANSWER, new ImpactAnalysisResult(List.of("P", "A", "B"), true, List.of(), "merge A and B into one step"), Set.of());

        var ids = outcome.merged().getNodes().stream().map(ElementNode::getId).toList();
        assertTrue(!ids.contains("A") && !ids.contains("B") && ids.contains("D"), "merged model: " + outcome.merged().serialize());
    }
}
