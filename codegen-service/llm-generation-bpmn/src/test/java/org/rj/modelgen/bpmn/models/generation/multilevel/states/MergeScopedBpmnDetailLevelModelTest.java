package org.rj.modelgen.bpmn.models.generation.multilevel.states;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.bpmn.intrep.model.ElementNode;
import org.rj.modelgen.bpmn.models.generation.multilevel.data.ImpactAnalysisResult;
import org.rj.modelgen.llm.models.generation.multilevel.data.MultiLevelModelStandardPayloadData;
import org.rj.modelgen.llm.state.ModelInterfacePayload;
import org.rj.modelgen.llm.state.ModelInterfaceSignal;
import org.rj.modelgen.llm.statemodel.signals.common.StandardSignals;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class MergeScopedBpmnDetailLevelModelTest {

    private static BpmnIntermediateModel merge(String original, String generated, ImpactAnalysisResult impact) {
        final var payload = new ModelInterfacePayload();
        payload.put(MultiLevelModelStandardPayloadData.SerializedReverseRender, original);
        payload.put(MultiLevelModelStandardPayloadData.DetailLevelModel, generated);
        payload.put(MultiLevelModelStandardPayloadData.ImpactAnalysis, impact);

        final var signal = new ModelInterfaceSignal(StandardSignals.SUCCESS);
        signal.setPayload(payload);
        new MergeScopedBpmnDetailLevelModel().invoke(signal).block();

        final String merged = payload.get(MultiLevelModelStandardPayloadData.DetailLevelModel);
        return BpmnIntermediateModel.fromJson(new JSONObject(merged));
    }

    private static Optional<ElementNode> node(BpmnIntermediateModel model, String id) {
        return model.getNodes().stream().filter(n -> id.equals(n.getId())).findFirst();
    }

    private static final String MODEL_WITH_EVENT_SUBPROCESS = """
            {"nodes":[
              {"id":"processConfig","name":"Process Config","elementType":"processConfig","connectedTo":[]},
              {"id":"start","name":"Start","elementType":"startEvent","connectedTo":[{"targetNode":"mainScript"}]},
              {"id":"mainScript","name":"Main script","elementType":"scriptTask","connectedTo":[{"targetNode":"end"}]},
              {"id":"end","name":"End","elementType":"endEvent","connectedTo":[]}
            ],"subModels":[{"nodes":[
              {"id":"subStart","name":"Message start","elementType":"messageStartEvent","connectedTo":[{"targetNode":"subScript"}]},
              {"id":"subScript","name":"Add assignee","elementType":"scriptTask","connectedTo":[{"targetNode":"subEnd"}]},
              {"id":"subEnd","name":"Done","elementType":"endEvent","connectedTo":[]}
            ],"subProcessConfig":{"subProcessId":"Activity_sub","subProcessName":"Add assignee","triggeredByEvent":true}}]}
            """;

    private static List<String> ids(List<ElementNode> nodes) {
        return nodes.stream().map(ElementNode::getId).toList();
    }

    @Test
    void newNodesReturnedFlatBetweenSubprocessNodesArePlacedInThatSubprocess() {
        final String generated = """
                {"nodes":[
                  {"id":"subStart","name":"Message start","elementType":"messageStartEvent","connectedTo":[{"targetNode":"logPayload"}]},
                  {"id":"logPayload","name":"Log payload","elementType":"scriptTask","connectedTo":[{"targetNode":"logTime"}]},
                  {"id":"logTime","name":"Log time","elementType":"scriptTask","connectedTo":[{"targetNode":"subScript"}]},
                  {"id":"subScript","name":"Add assignee","elementType":"scriptTask","connectedTo":[{"targetNode":"subEnd"}]}
                ],"commentary":"Added two logging steps to the Add assignee subprocess."}
                """;
        final var impact = new ImpactAnalysisResult(List.of("subStart", "subScript"), true, List.of(), "add logging after the message start");

        final var merged = merge(MODEL_WITH_EVENT_SUBPROCESS, generated, impact);

        assertEquals(List.of("processConfig", "start", "mainScript", "end"), ids(merged.getNodes()));
        assertEquals(1, merged.getSubModels().size());
        final var sub = merged.getSubModels().get(0);
        assertEquals("Activity_sub", sub.getSubProcessConfig().getSubProcessId());
        assertEquals(List.of("subStart", "subScript", "subEnd", "logPayload", "logTime"), ids(sub.getNodes()));
        assertEquals("logPayload", node(sub, "subStart").orElseThrow().getConnectedTo().iterator().next().getTargetNode());
    }

    @Test
    void aNewNodeReturnedFlatBetweenMainProcessNodesStaysInTheMainProcess() {
        final String generated = """
                {"nodes":[
                  {"id":"start","name":"Start","elementType":"startEvent","connectedTo":[{"targetNode":"logUser"}]},
                  {"id":"logUser","name":"Log user","elementType":"scriptTask","connectedTo":[{"targetNode":"mainScript"}]}
                ],"commentary":"Added a logging step after the start event."}
                """;
        final var impact = new ImpactAnalysisResult(List.of("start"), true, List.of(), "add logging after the start event");

        final var merged = merge(MODEL_WITH_EVENT_SUBPROCESS, generated, impact);

        assertEquals(List.of("processConfig", "start", "mainScript", "end", "logUser"), ids(merged.getNodes()));
        assertEquals(List.of("subStart", "subScript", "subEnd"), ids(merged.getSubModels().get(0).getNodes()));
    }

    @Test
    void aFlatEditOfANodeInsideAnExistingSubprocessMergesBackIntoItsSubModel() {
        final String original = """
                {"nodes":[
                  {"id":"processConfig","name":"Process Config","elementType":"processConfig","connectedTo":[]},
                  {"id":"start","name":"Start","elementType":"startEvent","connectedTo":[{"targetNode":"mainScript"}]},
                  {"id":"mainScript","name":"Main script","elementType":"scriptTask","connectedTo":[{"targetNode":"end"}],
                   "inputs":[{"name":"script","value":"def m = 1","variableSource":"SCRIPT"}]},
                  {"id":"end","name":"End","elementType":"endEvent","connectedTo":[]}
                ],"subModels":[{"nodes":[
                  {"id":"subStart","name":"Message start","elementType":"messageStartEvent","connectedTo":[{"targetNode":"subScript"}],
                   "inputs":[{"name":"messageRef","value":"com.example.addAssignee","variableSource":"CONSTANT"}]},
                  {"id":"subScript","name":"Add assignee","elementType":"scriptTask","connectedTo":[{"targetNode":"subEnd"}],
                   "inputs":[{"name":"script","value":"def x = 1","variableSource":"SCRIPT"}]},
                  {"id":"subEnd","name":"Done","elementType":"endEvent","connectedTo":[]}
                ],"subProcessConfig":{"subProcessId":"Activity_sub","subProcessName":"Add assignee","triggeredByEvent":true}}]}
                """;
        final String generated = """
                {"nodes":[
                  {"id":"subScript","name":"Add assignee","elementType":"scriptTask","connectedTo":[{"targetNode":"subEnd"}],
                   "inputs":[{"name":"script","value":"def x = 2","variableSource":"SCRIPT"}]}
                ],"commentary":"Updated the Add assignee script."}
                """;
        final var impact = new ImpactAnalysisResult(List.of("subScript"), false, List.of(), "edit the script in the subprocess");

        final var merged = merge(original, generated, impact);

        assertEquals(4, merged.getNodes().size());
        assertEquals("def m = 1", node(merged, "mainScript").orElseThrow().getInputs().get(0).getValue());
        assertEquals(1, merged.getSubModels().size());
        final var sub = merged.getSubModels().get(0);
        assertEquals("Activity_sub", sub.getSubProcessConfig().getSubProcessId());
        assertEquals("Add assignee", sub.getSubProcessConfig().getSubProcessName());
        assertTrue(sub.getSubProcessConfig().isTriggeredByEvent());
        assertEquals(List.of("subStart", "subScript", "subEnd"), sub.getNodes().stream().map(ElementNode::getId).toList());
        assertEquals("def x = 2", node(sub, "subScript").orElseThrow().getInputs().get(0).getValue());
        assertEquals("com.example.addAssignee", node(sub, "subStart").orElseThrow().getInputs().get(0).getValue());
    }
}
