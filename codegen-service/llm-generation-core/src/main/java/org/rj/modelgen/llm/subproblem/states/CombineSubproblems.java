package org.rj.modelgen.llm.subproblem.states;

import org.rj.modelgen.llm.models.generation.multilevel.data.MultiLevelModelStandardPayloadData;
import org.rj.modelgen.llm.state.ModelInterfaceSignal;
import org.rj.modelgen.llm.statemodel.data.common.StandardModelData;
import org.rj.modelgen.llm.subproblem.data.SubproblemDecompositionPayloadData;
import org.rj.modelgen.llm.subproblem.data.SubproblemDecompositionSignals;
import org.rj.modelgen.llm.subproblem.data.SubproblemDetails;
import org.rj.modelgen.llm.util.Result;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.stream.IntStream;

public abstract class CombineSubproblems extends SubproblemDecompositionBaseState {
    private static final Logger LOG = LoggerFactory.getLogger(CombineSubproblems.class);
    private String inputKey = MultiLevelModelStandardPayloadData.DetailLevelModel.toString();
    private String outputKey = MultiLevelModelStandardPayloadData.DetailLevelModel.toString();

    public CombineSubproblems() {
        super(CombineSubproblems.class);
    }

    public CombineSubproblems(Class<? extends CombineSubproblems> cls) {
        super(cls);
    }

    @Override
    public String getSuccessSignalId() {
        return SubproblemDecompositionSignals.SubproblemDecompositionCompleted.toString();
    }

    @Override
    protected Mono<ModelInterfaceSignal> execute(ModelInterfaceSignal inputSignal) {
        // If problem decomposition is disabled we can just continue, since the full generation result will already
        // be present in `ResponseContent` (and any explicit output key) for the rest of the model to work on
        if (!shouldDecomposeIntoSubproblems()) {
            LOG.info("Subproblem decomposition is disabled; continuing with full computed solution");
            return outboundSignal(SubproblemDecompositionSignals.SubproblemDecompositionCompleted, "Subproblem decomposition is not enabled").mono();
        }

        if (getPayload().get(SubproblemDecompositionPayloadData.CurrentSubproblem) != null
                && getPayload().get(SubproblemDecompositionPayloadData.SubproblemCount) != null
                && getPayload().hasData(inputKey)) {

            final Integer currentSubproblemId = getPayload().getOrThrow(SubproblemDecompositionPayloadData.CurrentSubproblem, () -> new RuntimeException("No subproblem ID in payload"));
            final var currentSubproblemResult = getPayload().getOrThrow(inputKey, () -> new RuntimeException("No current result present while processing subproblem " + currentSubproblemId));
            getPayload().put(subproblemResultContentKey(currentSubproblemId), currentSubproblemResult);

            // save model assets for this subproblem so they can be combined later
            final var currentAssets = getPayload().getData().get(StandardModelData.ModelAssets.toString());
            if (currentAssets != null) {
                final String assetsKey = String.format("%s-%d", SubproblemDecompositionPayloadData.SubproblemAssetsContent, currentSubproblemId);
                getPayload().getData().put(assetsKey, currentAssets);
            }

            // Do we have any more subproblems to solve?
            final Integer subproblemCount = getPayload().getOrThrow(SubproblemDecompositionPayloadData.SubproblemCount, () -> new RuntimeException("No subproblem count in payload"));
            if (currentSubproblemId < (subproblemCount - 1)) {
                if (getModel() != null) {
                    getModel().resetAllInvokeCounts();
                }
                if (getPayload().getData().get(StandardModelData.CanvasModel.toString()) != null) {
                    return outboundSignal(SubproblemDecompositionSignals.ProcessNextIntermediateModelSubproblem, "Process next subproblem").mono();
                } else {
                    return outboundSignal(SubproblemDecompositionSignals.ProcessNextSubproblem, "Process next subproblem").mono();
                }
            }
        }

        LOG.info("All subproblems processed; recombining into full problem solution");
        final var combineResult = triggerSubproblemCombination();
        if (combineResult.isErr()) {
            return error("Subproblem recombination failed: " + combineResult.getError());
        }

        LOG.info("Successfully recombined all subproblems into full problem solution");
        return outboundSignal(SubproblemDecompositionSignals.SubproblemDecompositionCompleted, "Subproblem recombination was successful").mono();
    }


    private Result<Void, String> triggerSubproblemCombination() {

        final boolean hasCanvas = getPayload().getData().get(StandardModelData.CanvasModel.toString()) != null;

        // Collect all subproblem requests and solutions for recombination
        final int subproblemCount = getSubproblemCount();
        final List<SubproblemDetails> subproblems = IntStream.range(0, subproblemCount)
                .mapToObj(i -> {
                    final String resultContent = getPayload().getOrElse(subproblemResultContentKey(i), (String) null);
                    final boolean keepOriginal = resultContent == null && i > 0 && hasCanvas;
                    if (resultContent == null && !keepOriginal) {
                        LOG.warn("Skipping subproblem {} during recombination: no result content found (subproblem likely failed during execution)", i);
                        return null;
                    }
                    final String requestContent = getPayload().getOrThrow(subproblemRequestContentKey(i),
                            () -> new RuntimeException("No subproblem request for ID " + i + " during recombination"));
                    if (keepOriginal) {
                        LOG.warn("Subproblem {} failed during execution; keeping its original content from the existing model", i);
                        return new SubproblemDetails(i, requestContent, requestContent);
                    }
                    return new SubproblemDetails(i, requestContent, resultContent);
                })
                .filter(java.util.Objects::nonNull)
                .toList();

        if (subproblems.isEmpty()) {
            return Result.Err("No successful subproblems available to recombine (all " + subproblemCount + " subproblems failed during execution)");
        }

        // Delegate to the subclass for recombination logic.  Store the result or return failure
        final var result = combineSubproblems(subproblems);
        if (result.isErr()) {
            LOG.error("Failed when recombining {} subproblems following execution: {}", subproblemCount, result.getError());
            return Result.Err(result.getError());
        }

        // Successfully recombined all subproblems, so store as the regular model result expected by downstream stages
        getPayload().put(outputKey, result.getValue());

        recordAudit("combined-solution", result.getValue());
        return Result.Ok();
    }


    /**
     * Perform subproblem recombination.  Accepts a list of subproblem details and recombines them into a single
     * problem solution
     * @param subproblems   The set of subproblems to be recombined
     */
    protected abstract Result<String, String> combineSubproblems(List<SubproblemDetails> subproblems);

    public CombineSubproblems withInputKey(String inputKey) {
        this.inputKey = inputKey;
        return this;
    }

    public<T extends Enum<?>> CombineSubproblems withInputKey(T inputKey) {
        return withInputKey(inputKey != null ? inputKey.toString() : null);
    }

    public String getInputKey() {
        return inputKey;
    }

    public CombineSubproblems withOutputKey(String outputKey) {
        this.outputKey = outputKey;
        return this;
    }

    public<T extends Enum<?>> CombineSubproblems withOutputKey(T outputKey) {
        return withOutputKey(outputKey != null ? outputKey.toString() : null);
    }

    public String getOutputKey() {
        return outputKey;
    }
}
