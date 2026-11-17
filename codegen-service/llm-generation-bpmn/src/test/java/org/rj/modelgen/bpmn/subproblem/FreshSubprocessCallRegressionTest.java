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
}
