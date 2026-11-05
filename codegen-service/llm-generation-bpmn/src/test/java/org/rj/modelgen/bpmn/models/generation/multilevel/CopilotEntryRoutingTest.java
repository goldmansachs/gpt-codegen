package org.rj.modelgen.bpmn.models.generation.multilevel;

import org.junit.jupiter.api.Test;
import org.rj.modelgen.bpmn.models.generation.base.signals.BpmnGenerationSignals;
import org.rj.modelgen.bpmn.models.generation.common.BpmnAdditionalModelStates;
import org.rj.modelgen.bpmn.models.generation.multilevel.data.ImpactAnalysisResult;
import org.rj.modelgen.bpmn.models.generation.multilevel.states.InsertSyntheticBpmnComponents;
import org.rj.modelgen.llm.models.generation.multilevel.MultiLevelGenerationModelStates;
import org.rj.modelgen.llm.models.generation.multilevel.data.MultiLevelModelStandardPayloadData;
import org.rj.modelgen.llm.beans.StateEvent;
import org.rj.modelgen.llm.state.ModelInterfaceInputPayload;
import org.rj.modelgen.llm.state.ModelInterfaceState;
import org.rj.modelgen.llm.state.ModelInterfaceStateMachine;
import org.rj.modelgen.llm.state.ModelInterfaceStateMachineCustomization;
import org.rj.modelgen.llm.state.ModelInterfaceTransitionRule;
import org.rj.modelgen.llm.state.ModelInterfaceTransitionRules;
import org.rj.modelgen.llm.statemodel.signals.common.StandardSignals;
import org.rj.modelgen.llm.statemodel.states.common.ExecuteLogic;
import org.rj.modelgen.llm.subproblem.data.SubproblemDecompositionPayloadData;
import org.rj.modelgen.llm.util.Result;
import reactor.core.publisher.Mono;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CopilotEntryRoutingTest {

    private static String nextState(ModelInterfaceStateMachineCustomization customization, Object fromState, String signal) {
        return customization.getNewRules().stream()
                .filter(rule -> rule.getCurrentStateId().equals(fromState.toString()) && rule.getOutputSignalId().equals(signal))
                .map(ModelInterfaceTransitionRule.Reference::getNextStateId)
                .findFirst()
                .orElse(null);
    }

    @Test
    void aCopilotEditSkipsTheSanitizingPrePass() {
        final var customization = BpmnMultiLevelGenerationModel.evaluateImpactAnalysisRouting(new ModelInterfaceStateMachineCustomization());
        final var evaluate = BpmnAdditionalModelStates.EvaluateImpactAnalysis;

        assertEquals(BpmnAdditionalModelStates.InitializeBpmnPayload.toString(), nextState(customization, evaluate, StandardSignals.SUCCESS.toString()));
        assertEquals(BpmnAdditionalModelStates.InitializeBpmnData.toString(), nextState(customization, evaluate, StandardSignals.SKIPPED.toString()));
        assertEquals(MultiLevelGenerationModelStates.Complete.toString(), nextState(customization, evaluate, BpmnGenerationSignals.NoGenerationRequired.toString()));
    }

    @Test
    void aFreshGenerationStillGoesThroughTheSanitizingPrePass() {
        final var customization = BpmnMultiLevelGenerationModel.evaluateImpactAnalysisRouting(new ModelInterfaceStateMachineCustomization());

        assertEquals(MultiLevelGenerationModelStates.SanitizingPrePass.toString(),
                nextState(customization, BpmnAdditionalModelStates.EvaluateImpactAnalysis, BpmnGenerationSignals.InitialGenerationRequired.toString()));
    }

    private static ModelInterfaceState stub(String id) {
        return new ExecuteLogic() {
            @Override
            protected Mono<Result<Void, String>> executeLogic() {
                return Mono.just(Result.Ok());
            }
        }.withOverriddenId(id);
    }

    private static String nextStateAfterSyntheticComponents(boolean copilot, ImpactAnalysisResult impact) {
        final var insert = new InsertSyntheticBpmnComponents(List.of()).withOverriddenId("insert");
        final var fullIr = stub("fullIr");
        final var forward = stub("forward");
        final var rules = new ModelInterfaceTransitionRules(List.of(
                new ModelInterfaceTransitionRule(insert, BpmnGenerationSignals.CopilotEditRequired.toString(), fullIr),
                new ModelInterfaceTransitionRule(insert, StandardSignals.SUCCESS.toString(), forward)));

        final var payload = new ModelInterfaceInputPayload("session-1", "request", null);
        if (copilot) {
            payload.put(SubproblemDecompositionPayloadData.CurrentSubproblem, 0);
            payload.put(SubproblemDecompositionPayloadData.SubproblemCount, 1);
            payload.put(MultiLevelModelStandardPayloadData.ReverseRenderedIntermediateModel, "{}");
            payload.put(MultiLevelModelStandardPayloadData.SerializedReverseRender, "{\"nodes\":[]}");
        }
        if (impact != null) payload.put(MultiLevelModelStandardPayloadData.ImpactAnalysis, impact);

        final var machine = new ModelInterfaceStateMachine(ModelInterfaceStateMachine.class, null, List.of(insert, fullIr, forward), rules);
        final List<String> insertEvents = new ArrayList<>();
        machine.addStateListener(event -> {
            if (event.getState() == insert) {
                insertEvents.add(event.getStateEvent() + ":" + event.getSignal().getPayload().get(SubproblemDecompositionPayloadData.CurrentSubproblem.toString()));
            }
        });
        final var result = machine.execute("insert", StandardSignals.SUCCESS, payload).block();

        if (copilot) {
            assertEquals(List.of(StateEvent.START + ":0", StateEvent.END + ":0"), insertEvents);
            assertEquals(1, (int) payload.getOrElse(SubproblemDecompositionPayloadData.SubproblemCount.toString(), 0));
            assertEquals("{\"nodes\":[]}", payload.getOrElse(SubproblemDecompositionPayloadData.SubproblemRequestContent + "-0", (String) null));
        }
        return result.getExecutionPath().get(1).getState().getId();
    }

    @Test
    void aCopilotEditAlwaysRunsAsOneSubproblemOverTheFullModel() {
        final var withoutNewNodes = new ImpactAnalysisResult(List.of("node1"), false, List.of(), "reason");
        final var withNewNodes = new ImpactAnalysisResult(List.of("node1"), true, List.of(), "reason");

        assertEquals("fullIr", nextStateAfterSyntheticComponents(true, withoutNewNodes));
        assertEquals("fullIr", nextStateAfterSyntheticComponents(true, withNewNodes));
        assertEquals("fullIr", nextStateAfterSyntheticComponents(true, null));
    }

    @Test
    void aFreshGenerationIsUnaffectedByTheCopilotPath() {
        assertEquals("forward", nextStateAfterSyntheticComponents(false, null));
        assertTrue(!"fullIr".equals(nextStateAfterSyntheticComponents(false, new ImpactAnalysisResult(List.of(), true, List.of(), "reason"))));
    }
}
