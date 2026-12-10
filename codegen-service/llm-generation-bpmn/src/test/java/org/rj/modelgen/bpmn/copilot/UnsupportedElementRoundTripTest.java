package org.rj.modelgen.bpmn.copilot;

import org.camunda.bpm.model.bpmn.instance.IntermediateCatchEvent;
import org.camunda.bpm.model.bpmn.instance.IntermediateThrowEvent;
import org.camunda.bpm.model.bpmn.instance.LinkEventDefinition;
import org.camunda.bpm.model.bpmn.instance.SequenceFlow;
import org.camunda.bpm.model.bpmn.instance.SignalEventDefinition;
import org.camunda.bpm.model.bpmn.instance.Task;
import org.junit.jupiter.api.Test;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.bpmn.intrep.model.ElementConnection;
import org.rj.modelgen.bpmn.intrep.model.ElementNode;
import org.rj.modelgen.bpmn.intrep.model.rendering.UnsupportedElementNode;
import org.rj.modelgen.bpmn.models.generation.multilevel.data.ImpactAnalysisResult;
import org.rj.modelgen.bpmn.intrep.model.snapshot.RenderBaseline;
import org.rj.modelgen.bpmn.models.generation.validation.ValidateBpmnModel;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.NodeTypes.UNSUPPORTED_ELEMENT;

// Elements the component library has no definition for (link/signal events, a blank task) are kept as read-only placeholders
// rather than failing reverse render, and come back from a copilot edit exactly as they were.
class UnsupportedElementRoundTripTest {

    private static final String SOURCE = """
            <?xml version="1.0" encoding="UTF-8"?>
            <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL" id="defs" targetNamespace="http://example.com">
              <bpmn:signal id="Sig" name="go"/>
              <bpmn:process id="P" isExecutable="true">
                <bpmn:startEvent id="Start"><bpmn:outgoing>F1</bpmn:outgoing></bpmn:startEvent>
                <bpmn:sequenceFlow id="F1" sourceRef="Start" targetRef="Work"/>
                <bpmn:serviceTask id="Work" name="Work"><bpmn:incoming>F1</bpmn:incoming><bpmn:outgoing>F2</bpmn:outgoing></bpmn:serviceTask>
                <bpmn:sequenceFlow id="F2" sourceRef="Work" targetRef="LinkOut"/>
                <bpmn:intermediateThrowEvent id="LinkOut" name="Jump">
                  <bpmn:incoming>F2</bpmn:incoming><bpmn:outgoing>F3</bpmn:outgoing>
                  <bpmn:linkEventDefinition id="LD" name="L1"/>
                </bpmn:intermediateThrowEvent>
                <bpmn:sequenceFlow id="F3" sourceRef="LinkOut" targetRef="Blank"/>
                <bpmn:task id="Blank" name="Do something"><bpmn:incoming>F3</bpmn:incoming><bpmn:outgoing>F4</bpmn:outgoing></bpmn:task>
                <bpmn:sequenceFlow id="F4" sourceRef="Blank" targetRef="SignalWait"/>
                <bpmn:intermediateCatchEvent id="SignalWait" name="Wait for go">
                  <bpmn:incoming>F4</bpmn:incoming><bpmn:outgoing>F5</bpmn:outgoing>
                  <bpmn:signalEventDefinition id="SD" signalRef="Sig"/>
                </bpmn:intermediateCatchEvent>
                <bpmn:sequenceFlow id="F5" sourceRef="SignalWait" targetRef="Done"/>
                <bpmn:endEvent id="Done"><bpmn:incoming>F5</bpmn:incoming></bpmn:endEvent>
              </bpmn:process>
            </bpmn:definitions>
            """;

    private static ElementNode node(BpmnIntermediateModel model, String id) {
        return model.getNodes().stream().filter(n -> id.equals(n.getId())).findFirst().orElseThrow();
    }

    @Test
    void reverseRenderKeepsUnrecognisedElementsAsReadOnlyPlaceholdersInTheGraph() {
        BpmnIntermediateModel model = CopilotPipeline.reverseRender(SOURCE);

        for (String id : List.of("LinkOut", "Blank", "SignalWait")) {
            ElementNode placeholder = node(model, id);
            assertEquals(UNSUPPORTED_ELEMENT, placeholder.getElementType(), id);
            assertEquals(true, placeholder.getProperties().get(UnsupportedElementNode.READ_ONLY_PROPERTY), id);
        }
        assertEquals("intermediateThrowEvent (linkEventDefinition)", node(model, "LinkOut").getProperties().get(UnsupportedElementNode.BPMN_TYPE_PROPERTY));
        assertEquals("task", node(model, "Blank").getProperties().get(UnsupportedElementNode.BPMN_TYPE_PROPERTY));
        assertEquals("Jump", node(model, "LinkOut").getName());
        assertEquals(List.of("LinkOut"), node(model, "Work").getConnectedTo().stream().map(ElementConnection::getTargetNode).toList());
        assertEquals(List.of("Blank"), node(model, "LinkOut").getConnectedTo().stream().map(ElementConnection::getTargetNode).toList());
        assertEquals(List.of("Done"), node(model, "SignalWait").getConnectedTo().stream().map(ElementConnection::getTargetNode).toList());
        assertNotNull(model.getReverseRenderSnapshot().findNode("LinkOut").orElseThrow().getElementXml());
    }

    @Test
    void unrecognisedElementsComeBackVerbatimAfterAnEditElsewhere() {
        BpmnIntermediateModel reverseRendered = CopilotPipeline.reverseRender(SOURCE);
        String answer = CopilotPipeline.echo(reverseRendered, model -> node(model, "Work").setName("Work harder"), "Work");

        var outcome = CopilotPipeline.run(SOURCE, answer, new ImpactAnalysisResult(List.of("Work"), false, List.of(), "rename"), Set.of());

        var baseline = RenderBaseline.of(outcome.reverseRendered().getReverseRenderSnapshot(), outcome.reverseRendered().serialize());
        var placeholderErrors = new ValidateBpmnModel(CopilotPipeline.LIBRARY, CopilotPipeline.GLOBALS)
                .validate(outcome.merged(), Set.of(), false, baseline).stream()
                .filter(e -> Set.of("LinkOut", "Blank", "SignalWait").contains(e.getLocation()))
                .toList();
        assertTrue(placeholderErrors.isEmpty(), placeholderErrors.toString());
        IntermediateThrowEvent link = outcome.rendered().getModelElementById("LinkOut");
        assertEquals("Jump", link.getName());
        assertEquals("L1", ((LinkEventDefinition) link.getEventDefinitions().iterator().next()).getName());
        IntermediateCatchEvent signal = outcome.rendered().getModelElementById("SignalWait");
        assertTrue(signal.getEventDefinitions().iterator().next() instanceof SignalEventDefinition, outcome.xml());
        Task blank = outcome.rendered().getModelElementById("Blank");
        assertEquals("Do something", blank.getName());
        assertEquals("task", blank.getElementType().getTypeName());
        assertEquals("LinkOut", ((SequenceFlow) outcome.rendered().getModelElementById("F2")).getTarget().getId());
        assertEquals("Blank", ((SequenceFlow) outcome.rendered().getModelElementById("F3")).getTarget().getId());
        assertEquals("Done", ((SequenceFlow) outcome.rendered().getModelElementById("F5")).getTarget().getId());
        assertEquals(1, link.getOutgoing().size());
        assertEquals(1, link.getIncoming().size());
        assertTrue(outcome.xml().contains("Sig"), "the signal definition is kept");
    }

    @Test
    void aPlaceholderCannotBeIntroducedByTheModel() {
        BpmnIntermediateModel reverseRendered = CopilotPipeline.reverseRender(SOURCE);
        BpmnIntermediateModel candidate = new BpmnIntermediateModel();
        candidate.getNodes().addAll(reverseRendered.getNodes());
        ElementNode invented = new UnsupportedElementNode("Invented", "Invented");
        invented.setConnectedTo(List.of());
        candidate.addNode(invented);
        var baseline = RenderBaseline.of(reverseRendered.getReverseRenderSnapshot(), reverseRendered.serialize());

        var errors = new ValidateBpmnModel(CopilotPipeline.LIBRARY, CopilotPipeline.GLOBALS)
                .validate(candidate, Set.of(), false, baseline);

        assertTrue(errors.stream().anyMatch(e -> "Invented".equals(e.getLocation()) && e.getError().contains("read-only")), errors.toString());
    }
}
