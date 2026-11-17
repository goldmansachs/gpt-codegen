package org.rj.modelgen.llm.subproblem.states;

import org.junit.jupiter.api.Test;
import org.rj.modelgen.llm.models.generation.multilevel.states.ParallelSubproblemExecution;
import org.rj.modelgen.llm.state.ModelInterfaceInputPayload;
import org.rj.modelgen.llm.state.ModelInterfaceState;
import org.rj.modelgen.llm.state.ModelInterfaceStateMachine;
import org.rj.modelgen.llm.state.ModelInterfaceTransitionRules;
import org.rj.modelgen.llm.statemodel.data.common.StandardModelData;
import org.rj.modelgen.llm.statemodel.signals.common.StandardSignals;
import org.rj.modelgen.llm.subproblem.data.SubproblemDecompositionPayloadData;
import org.rj.modelgen.llm.subproblem.data.SubproblemDetails;
import org.rj.modelgen.llm.subproblem.data.SubproblemExecutionResult;
import org.rj.modelgen.llm.util.Result;
import reactor.core.publisher.Mono;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CombineSubproblemsFallbackTest {

    private static final class Recording extends CombineSubproblems {
        final List<SubproblemDetails> combined = new ArrayList<>();

        @Override
        protected Result<String, String> combineSubproblems(List<SubproblemDetails> subproblems) {
            combined.addAll(subproblems);
            return Result.Ok("combined");
        }
    }

    private static ModelInterfaceInputPayload payloadWithResults(boolean withCanvas, String... results) {
        final var payload = new ModelInterfaceInputPayload("session-1", "request", null);
        payload.put(SubproblemDecompositionPayloadData.SubproblemCount, results.length);
        for (int i = 0; i < results.length; i++) {
            payload.put(SubproblemDecompositionPayloadData.SubproblemRequestContent + "-" + i, "original-" + i);
            if (results[i] != null) payload.put(SubproblemDecompositionPayloadData.SubproblemResultContent + "-" + i, results[i]);
        }
        if (withCanvas) payload.put(StandardModelData.CanvasModel, "<canvas/>");
        return payload;
    }

    private static void run(ModelInterfaceState state, ModelInterfaceInputPayload payload) {
        new ModelInterfaceStateMachine(ModelInterfaceStateMachine.class, null, List.of(state), new ModelInterfaceTransitionRules(List.of()))
                .execute(state.getId(), StandardSignals.SUCCESS, payload).block();
    }

    @Test
    void anExistingModelKeepsTheOriginalOfAFailedSubprocess() {
        final var combine = new Recording();
        combine.withOverriddenId("combine");
        final var payload = payloadWithResults(true, "main-result", "sub-result", null);

        run(combine, payload);

        assertEquals(List.of("main-result", "sub-result", "original-2"), combine.combined.stream().map(SubproblemDetails::result).toList());
    }

    @Test
    void aFailedMainProcessIsNeverRestored() {
        final var combine = new Recording();
        combine.withOverriddenId("combine");

        run(combine, payloadWithResults(true, null, "sub-result", "other-result"));

        assertEquals(List.of(1, 2), combine.combined.stream().map(SubproblemDetails::subproblemId).toList());
    }

    @Test
    void freshGenerationStillSkipsAFailedSubproblem() {
        final var combine = new Recording();
        combine.withOverriddenId("combine");

        run(combine, payloadWithResults(false, "main-result", "sub-result", null));

        assertEquals(List.of(0, 1), combine.combined.stream().map(SubproblemDetails::subproblemId).toList());
    }

    @Test
    void parallelExecutionStillFailsTheRunWhenTheMainSubproblemFails() {
        final var parallel = new ParallelSubproblemExecution((id, payload) -> Mono.just(id == 0
                ? SubproblemExecutionResult.failed(id, "main failed")
                : SubproblemExecutionResult.success(id, "result-" + id, null)));
        parallel.withOverriddenId("parallel");
        final var payload = new ModelInterfaceInputPayload("session-1", "request", null);
        payload.put(SubproblemDecompositionPayloadData.SubproblemCount, 2);

        final var result = new ModelInterfaceStateMachine(ModelInterfaceStateMachine.class, null, List.of(parallel), new ModelInterfaceTransitionRules(List.of()))
                .execute("parallel", StandardSignals.SUCCESS, payload).block();

        assertFalse(result.isSuccessful());
        assertTrue(result.getResult().getLastError().contains("main failed"));
    }
}
