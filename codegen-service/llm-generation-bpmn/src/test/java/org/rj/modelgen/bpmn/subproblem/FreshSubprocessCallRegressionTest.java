package org.rj.modelgen.bpmn.subproblem;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.rj.modelgen.bpmn.generation.render.BasicBpmnModelGenerator;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.bpmn.intrep.model.ElementNode;
import org.rj.modelgen.llm.state.ModelInterfacePayload;
import org.rj.modelgen.llm.subproblem.data.SubproblemDecomposition;
import org.rj.modelgen.llm.subproblem.data.SubproblemDetails;
import org.camunda.bpm.model.bpmn.Bpmn;
import org.camunda.bpm.model.bpmn.BpmnModelInstance;
import org.camunda.bpm.model.bpmn.instance.SequenceFlow;
import org.camunda.bpm.model.bpmn.instance.SubProcess;
import org.rj.modelgen.llm.intrep.IntermediateModelParser;
import org.rj.modelgen.llm.util.Util;

import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FreshSubprocessCallRegressionTest {

    private static final String MAIN = """
            {"nodes":[
              {"id":"Start","name":"Start","elementType":"startEvent","connectedTo":[{"targetNode":"CallFulfilment"}]},
              {"id":"CallFulfilment","name":"Call Fulfilment","elementType":"subprocessCallNode","connectedTo":[{"targetNode":"End"}],
               "inputs":[{"name":"subProcessId","value":"SP1","variableSource":"CONSTANT"},
                         {"name":"subProcessName","value":"Fulfilment","variableSource":"CONSTANT"}]},
              {"id":"End","name":"End","elementType":"endEvent","connectedTo":[]}]}
            """;

    private static final String SUB = """
            {"nodes":[
              {"id":"SubStart","name":"Start","elementType":"startEvent","connectedTo":[{"targetNode":"SubEnd"}]},
              {"id":"SubEnd","name":"End","elementType":"endEvent","connectedTo":[]}]}
            """;

    private static BpmnIntermediateModel combine(String decompositionId) {
        var payload = new ModelInterfacePayload();
        payload.put(SubproblemDecomposition.getSubproblemToSubprocessDataKey(1), decompositionId);
        var combine = new BpmnCombineSubproblems() {
            @Override
            protected ModelInterfacePayload getPayload() {
                return payload;
            }
        };
        var result = combine.combineSubproblems(List.of(new SubproblemDetails(0, MAIN, MAIN), new SubproblemDetails(1, SUB, SUB)));
        assertTrue(result.isOk(), String.valueOf(result.isOk() ? "" : result.getError()));
        return BpmnIntermediateModel.fromJson(new JSONObject(result.getValue()));
    }

    private static BpmnIntermediateModel subModel(BpmnIntermediateModel model, String subProcessId) {
        return model.getSubModels().stream()
                .filter(sm -> sm.getSubProcessConfig() != null && subProcessId.equals(sm.getSubProcessConfig().getSubProcessId()))
                .findFirst().orElseThrow();
    }

    @Test
    void aCallNodeIsMatchedToItsSubprocessByNameWhenTheIdsDiffer() {
        BpmnIntermediateModel model = combine("Fulfilment");

        BpmnIntermediateModel fulfilment = subModel(model, "Fulfilment");
        assertFalse(fulfilment.isTriggeredByEvent(), "the call node's subprocess must stay inline, not become an event subprocess");
        ElementNode start = fulfilment.getNodes().stream().filter(n -> "SubStart".equals(n.getId())).findFirst().orElseThrow();
        assertEquals("startEvent", start.getElementType());
        ElementNode call = model.getNodes().stream().filter(n -> "CallFulfilment".equals(n.getId())).findFirst().orElseThrow();
        assertEquals("Fulfilment", call.findInput("subProcessId").orElseThrow().getValue());
    }

    // The pre-render model of a real fresh generation (no LLM involved): the plan's SP1 call node ended up with an event sub-model.
    @Test
    void anUnmatchedCallNodeStillLeadsToTheNodeAfterIt() {
        BpmnIntermediateModel model = new IntermediateModelParser<>(BpmnIntermediateModel.class)
                .parse(Util.loadStringResource("regression/fresh-unmatched-subprocess-call-prerender.json"))
                .orElseThrow(err -> new IllegalStateException(err));
        BpmnModelInstance rendered = new BasicBpmnModelGenerator().generateModel(model).getValue();
        String xml = Bpmn.convertToString(rendered);

        assertNotNull(rendered.getModelElementById("endEvent"), "the end event after the call node must be rendered: " + xml);
        SubProcess call = rendered.getModelElementById("callFulfilmentSubprocess");
        assertEquals(List.of("endEvent"), call.getOutgoing().stream().map(SequenceFlow::getTarget).map(t -> t.getId()).toList(), xml);
    }

    private static final String SHARED_IDS = """
            {"nodes":[
              {"id":"processConfig","name":"Process Config","elementType":"processConfig","connectedTo":[]},
              {"id":"start","name":"Start","elementType":"startEvent","connectedTo":[{"targetNode":"call1"}]},
              {"id":"call1","name":"Call SP1","elementType":"subprocessCallNode","connectedTo":[{"targetNode":"end"}]},
              {"id":"end","name":"End","elementType":"endEvent","connectedTo":[]}
            ],
            "subModels":[{"subProcessConfig":{"subProcessId":"SP1"},"nodes":[
              {"id":"start","name":"Sub start","elementType":"startEvent","connectedTo":[{"targetNode":"decide"}]},
              {"id":"decide","name":"Decide","elementType":"exclusiveGateway","connectedTo":[{"targetNode":"end"},{"targetNode":"other"}],
               "inputs":[{"name":"defaultPath","value":"end","variableSource":"CONSTANT"}]},
              {"id":"other","name":"Other","elementType":"scriptTask","connectedTo":[{"targetNode":"end"}],
               "inputs":[{"name":"script","value":"def v = getVariable('v', 'start')","variableSource":"SCRIPT"}]},
              {"id":"end","name":"Sub end","elementType":"endEvent","connectedTo":[]}]}]}
            """;

    private static List<String> ids(List<ElementNode> nodes) {
        return nodes.stream().map(ElementNode::getId).collect(Collectors.toList());
    }

    @Test
    void aSubprocessNodeThatUsesAnIdOfTheMainProcessGetsAPrefixedIdAndWhatPointsToItFollows() {
        final var model = BpmnIntermediateModel.fromJson(new JSONObject(SHARED_IDS));

        BpmnCombineSubproblems.ensureNodeIdUniqueness(model);

        final var body = model.getSubModels().get(0);
        assertEquals(List.of("SP1_start", "decide", "other", "SP1_end"), ids(body.getNodes()));
        final var decide = body.getNodes().get(1);
        assertEquals(List.of("SP1_end", "other"), decide.getConnectedTo().stream().map(c -> c.getTargetNode()).toList());
        assertEquals("SP1_end", decide.getInputs().get(0).getValue());
        assertEquals("SP1_end", body.getNodes().get(2).getConnectedTo().iterator().next().getTargetNode());
        assertEquals("def v = getVariable('v', 'SP1_start')", body.getNodes().get(2).getInputs().get(0).getValue());
        assertEquals(List.of("processConfig", "start", "call1", "end"), ids(model.getNodes()));
    }

    @Test
    void aModelWithUniqueIdsIsLeftAsItIs() {
        final String unique = """
                {"nodes":[
                  {"id":"start","name":"Start","elementType":"startEvent","connectedTo":[{"targetNode":"call1"}]},
                  {"id":"call1","name":"Call SP1","elementType":"subprocessCallNode","connectedTo":[]}
                ],
                "subModels":[{"subProcessConfig":{"subProcessId":"SP1"},"nodes":[
                  {"id":"subStart","name":"Sub start","elementType":"startEvent","connectedTo":[{"targetNode":"subEnd"}]},
                  {"id":"subEnd","name":"Sub end","elementType":"endEvent","connectedTo":[]}]}]}
                """;
        final var model = BpmnIntermediateModel.fromJson(new JSONObject(unique));

        BpmnCombineSubproblems.ensureNodeIdUniqueness(model);

        assertEquals(List.of("subStart", "subEnd"), ids(model.getSubModels().get(0).getNodes()));
        assertEquals("subEnd", model.getSubModels().get(0).getNodes().get(0).getConnectedTo().iterator().next().getTargetNode());
    }

    @Test
    void aNewIdNeverCollidesWithAnIdTheSubprocessAlreadyHas() {
        final String json = """
                {"nodes":[
                  {"id":"a","name":"A","elementType":"startEvent","connectedTo":[]}
                ],
                "subModels":[{"subProcessConfig":{"subProcessId":"SP1"},"nodes":[
                  {"id":"a","name":"Sub A","elementType":"startEvent","connectedTo":[{"targetNode":"SP1_a"}]},
                  {"id":"SP1_a","name":"Sub SP1_a","elementType":"endEvent","connectedTo":[]}]}]}
                """;
        final var model = BpmnIntermediateModel.fromJson(new JSONObject(json));

        BpmnCombineSubproblems.ensureNodeIdUniqueness(model);

        final var body = model.getSubModels().get(0);
        assertEquals(List.of("SP1_a_2", "SP1_a"), ids(body.getNodes()));
        assertEquals("SP1_a", body.getNodes().get(0).getConnectedTo().iterator().next().getTargetNode());
    }
}
