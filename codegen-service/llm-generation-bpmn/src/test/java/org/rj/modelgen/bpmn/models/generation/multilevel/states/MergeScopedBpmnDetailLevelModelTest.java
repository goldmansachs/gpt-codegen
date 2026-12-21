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

// An omitted affected node is restored, not treated as removed, unless the edit left it unreachable.
class MergeScopedBpmnDetailLevelModelTest {

    private static final String ORIGINAL = """
            {"nodes":[
              {"id":"processConfig","name":"Process Config","elementType":"processConfig","connectedTo":[]},
              {"id":"startProcess","name":"Start","elementType":"startEvent","connectedTo":[{"targetNode":"initEnvironment","description":"go"}]},
              {"id":"initEnvironment","name":"Initialize Environment","elementType":"scriptTask","connectedTo":[{"targetNode":"getEvent","description":"go"}],
               "inputs":[{"name":"script","value":"def x = 1","variableSource":"SCRIPT"}]},
              {"id":"getEvent","name":"Get the Event","elementType":"serviceTask","connectedTo":[]}
            ]}
            """;

    private static BpmnIntermediateModel merge(String original, String generated, ImpactAnalysisResult impact) {
        return merge(original, generated, impact, false);
    }

    private static BpmnIntermediateModel merge(String original, String generated, ImpactAnalysisResult impact, boolean retryOfMergedModel) {
        final var payload = new ModelInterfacePayload();
        if (retryOfMergedModel) payload.put(MultiLevelModelStandardPayloadData.MergedModelValidation, true);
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
    void restoresAnAffectedNodeTheLlmDidNotReturn() {
        // logRequestingUser leads into initEnvironment, so the omitted node stays reachable.
        final String generated = """
                {"nodes":[
                  {"id":"startProcess","name":"Start","elementType":"startEvent","connectedTo":[{"targetNode":"logRequestingUser","description":"go"}]},
                  {"id":"logRequestingUser","name":"Log Requesting User","elementType":"scriptTask","connectedTo":[{"targetNode":"initEnvironment","description":"go"}]}
                ]}
                """;
        final var impact = new ImpactAnalysisResult(List.of("startProcess", "initEnvironment"), true, List.of(), "add a logging step");

        final var merged = merge(ORIGINAL, generated, impact);

        final ElementNode initEnvironment = node(merged, "initEnvironment")
                .orElseThrow(() -> new AssertionError("initEnvironment must survive: it was never in removeNodeIds, and it's still reachable"));
        assertEquals("def x = 1", initEnvironment.getInputs().get(0).getValue(),
                "Its original configuration (script logic) must be preserved untouched");
    }

    @Test
    void aSubprocessKeepsItsNameAndIdWhenTheLlmReturnsOnlyNodes() {
        final String original = """
                {"nodes":[
                  {"id":"subStart","name":"Message start","elementType":"messageStartEvent","connectedTo":[{"targetNode":"subScript"}]},
                  {"id":"subScript","name":"Update owner","elementType":"scriptTask","connectedTo":[{"targetNode":"subEnd"}],
                   "inputs":[{"name":"script","value":"def x = 1","variableSource":"SCRIPT"}]},
                  {"id":"subEnd","name":"Done","elementType":"endEvent","connectedTo":[]}
                ],"subProcessConfig":{"subProcessId":"Activity_sub","subProcessName":"Update owner","triggeredByEvent":true}}
                """;
        final String generated = """
                {"nodes":[
                  {"id":"subScript","name":"Update owner","elementType":"scriptTask","connectedTo":[{"targetNode":"subEnd"}],
                   "inputs":[{"name":"script","value":"def x = 2","variableSource":"SCRIPT"}]}
                ]}
                """;
        final var impact = new ImpactAnalysisResult(List.of("subScript"), false, List.of(), "change the script");

        final var merged = merge(original, generated, impact);

        assertEquals("Update owner", merged.getSubProcessConfig().getSubProcessName());
        assertEquals("Activity_sub", merged.getSubProcessConfig().getSubProcessId());
        assertTrue(merged.getSubProcessConfig().isTriggeredByEvent());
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

    @Test
    void dropsARestoredNodeThatTheEditLeftUnreachable() {
        // initEnvironment is bypassed but not in removeNodeIds; restoring it would leave an orphan that fails graph validation.
        final String generated = """
                {"nodes":[
                  {"id":"startProcess","name":"Start","elementType":"startEvent","connectedTo":[{"targetNode":"getEvent","description":"go"}]}
                ]}
                """;
        final var impact = new ImpactAnalysisResult(List.of("startProcess", "initEnvironment"), false, List.of(), "skip straight to the event");

        final var merged = merge(ORIGINAL, generated, impact);

        assertTrue(node(merged, "initEnvironment").isEmpty(), "an unreachable restored node must be dropped, not kept as a dangling orphan");
        assertTrue(node(merged, "getEvent").isPresent());
    }

    @Test
    void keepsAnUntouchedNodeThatHasNoIncomingFlow() {
        final String original = """
                {"nodes":[
                  {"id":"startProcess","name":"Start","elementType":"startEvent","connectedTo":[{"targetNode":"getEvent","description":"go"}]},
                  {"id":"getEvent","name":"Get the Event","elementType":"serviceTask","connectedTo":[]},
                  {"id":"draftNote","name":"Draft step","elementType":"scriptTask","connectedTo":[]}
                ]}
                """;
        final String generated = """
                {"nodes":[
                  {"id":"startProcess","name":"Renamed Start","elementType":"startEvent","connectedTo":[{"targetNode":"getEvent","description":"go"}]}
                ]}
                """;
        final var impact = new ImpactAnalysisResult(List.of("startProcess"), false, List.of(), "rename the start event");

        final var merged = merge(original, generated, impact);

        assertTrue(node(merged, "draftNote").isPresent(), "a node the edit never affected must survive even with no incoming flow");
        assertTrue(node(merged, "getEvent").isPresent());
    }

    @Test
    void stillRemovesANodeExplicitlyListedInRemoveNodeIds() {
        final String generated = """
                {"nodes":[
                  {"id":"startProcess","name":"Start","elementType":"startEvent","connectedTo":[{"targetNode":"getEvent","description":"go"}]}
                ]}
                """;
        final var impact = new ImpactAnalysisResult(List.of("startProcess"), false, List.of("initEnvironment"), "remove the init step");

        final var merged = merge(ORIGINAL, generated, impact);

        assertTrue(node(merged, "initEnvironment").isEmpty(), "Explicit removeNodeIds must still delete the node");
        assertTrue(node(merged, "getEvent").isPresent());
    }

    @Test
    void usesTheGeneratedVersionOfAnAffectedNodeThatWasReturned() {
        final String generated = """
                {"nodes":[
                  {"id":"initEnvironment","name":"Initialize Environment","elementType":"scriptTask","connectedTo":[{"targetNode":"getEvent","description":"go"}],
                   "inputs":[{"name":"script","value":"def x = 2","variableSource":"SCRIPT"}]}
                ]}
                """;
        final var impact = new ImpactAnalysisResult(List.of("initEnvironment"), false, List.of(), "tweak the script");

        final var merged = merge(ORIGINAL, generated, impact);

        assertEquals("def x = 2", node(merged, "initEnvironment").orElseThrow().getInputs().get(0).getValue(),
                "When the LLM does return an affected node, its version must win");
    }

    @Test
    void restoresADroppedBoundaryEventNameOnAReturnedNode() {
        final String original = """
                {"nodes":[
                  {"id":"processConfig","name":"Process Config","elementType":"processConfig","connectedTo":[]},
                  {"id":"startProcess","name":"Start","elementType":"startEvent","connectedTo":[{"targetNode":"waitTask","description":"go"}]},
                  {"id":"waitTask","name":"Wait Task","elementType":"userTask","connectedTo":[{"targetNode":"getEvent","description":"go"}],
                   "events":[{"id":"timeoutEvent","name":"Timeout","eventType":"timerBoundaryEvent","connectedTo":[]}]},
                  {"id":"getEvent","name":"Get the Event","elementType":"serviceTask","connectedTo":[]}
                ]}
                """;
        final String generated = """
                {"nodes":[
                  {"id":"waitTask","name":"Wait Task","elementType":"userTask","connectedTo":[{"targetNode":"getEvent","description":"go"}],
                   "events":[{"id":"timeoutEvent","eventType":"timerBoundaryEvent","connectedTo":[]}]}
                ]}
                """;
        final var impact = new ImpactAnalysisResult(List.of("waitTask"), false, List.of(), "no real change");

        final var merged = merge(original, generated, impact);

        assertEquals("Timeout", node(merged, "waitTask").orElseThrow().getEvents().get(0).getName());
    }

    @Test
    void aRestoredNodeOnlyReachableViaABoundaryEventIsNotDroppedAsUnreachable() {
        final String original = """
                {"nodes":[
                  {"id":"processConfig","name":"Process Config","elementType":"processConfig","connectedTo":[]},
                  {"id":"startProcess","name":"Start","elementType":"startEvent","connectedTo":[{"targetNode":"waitTask","description":"go"}]},
                  {"id":"waitTask","name":"Wait Task","elementType":"userTask","connectedTo":[{"targetNode":"getEvent","description":"go"}],
                   "events":[{"id":"timeoutEvent","name":"Timeout","eventType":"timerBoundaryEvent","connectedTo":[{"targetNode":"escalationHandler","description":"escalate"}]}]},
                  {"id":"getEvent","name":"Get the Event","elementType":"serviceTask","connectedTo":[]},
                  {"id":"escalationHandler","name":"Escalation Handler","elementType":"scriptTask","connectedTo":[]}
                ]}
                """;
        final String generated = """
                {"nodes":[]}
                """;
        final var impact = new ImpactAnalysisResult(List.of("escalationHandler"), false, List.of(), "no real change");

        final var merged = merge(original, generated, impact);

        assertTrue(node(merged, "escalationHandler").isPresent(),
                "a node reachable only via a boundary event's escalation flow must not be dropped as unreachable");
    }

    @Test
    void theRetryOfAMergedModelDoesNotChangeTheConnectionsOfANode() {
        final String generated = """
                {"nodes":[
                  {"id":"mainScript","name":"Main script","elementType":"scriptTask","connectedTo":[{"targetNode":"subScript"}]}
                ]}
                """;
        final var impact = new ImpactAnalysisResult(List.of("mainScript"), false, List.of(), "fix the script");

        final var merged = merge(MODEL_WITH_EVENT_SUBPROCESS, generated, impact, true);

        final var mainScript = node(merged, "mainScript").orElseThrow();
        assertEquals(List.of("end"), mainScript.getConnectedTo().stream().map(c -> c.getTargetNode()).toList());
        assertEquals(List.of("subStart", "subScript", "subEnd"), ids(merged.getSubModels().get(0).getNodes()));
    }

    @Test
    void theRetryOfAMergedModelKeepsTheFixOfAScriptAndLeavesOutANewNode() {
        final String generated = """
                {"nodes":[
                  {"id":"mainScript","name":"Main script","elementType":"scriptTask","connectedTo":[{"targetNode":"extra"}],
                   "inputs":[{"name":"script","value":"setVariable('a', 1, 'Integer')","variableSource":"SCRIPT"}]},
                  {"id":"extra","name":"Extra","elementType":"scriptTask","connectedTo":[{"targetNode":"end"}]}
                ]}
                """;
        final var impact = new ImpactAnalysisResult(List.of("mainScript"), false, List.of(), "fix the script");

        final var merged = merge(MODEL_WITH_EVENT_SUBPROCESS, generated, impact, true);

        final var mainScript = node(merged, "mainScript").orElseThrow();
        assertEquals("setVariable('a', 1, 'Integer')", mainScript.getInputs().get(0).getValue());
        assertEquals(List.of("end"), mainScript.getConnectedTo().stream().map(c -> c.getTargetNode()).toList());
        assertEquals(List.of("processConfig", "start", "mainScript", "end"), ids(merged.getNodes()));
    }

    @Test
    void aScopedRetryThatIsNotOfAMergedModelKeepsTheConnectionsTheLlmGave() {
        final String generated = """
                {"nodes":[
                  {"id":"mainScript","name":"Main script","elementType":"scriptTask","connectedTo":[{"targetNode":"start"}]}
                ]}
                """;
        final var impact = new ImpactAnalysisResult(List.of("mainScript"), false, List.of(), "rewire");

        final var merged = merge(MODEL_WITH_EVENT_SUBPROCESS, generated, impact);

        assertEquals(List.of("start"), node(merged, "mainScript").orElseThrow().getConnectedTo().stream().map(c -> c.getTargetNode()).toList());
    }
}
