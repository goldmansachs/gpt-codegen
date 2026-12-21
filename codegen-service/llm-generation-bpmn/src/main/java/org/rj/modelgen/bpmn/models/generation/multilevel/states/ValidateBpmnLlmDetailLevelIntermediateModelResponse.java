package org.rj.modelgen.bpmn.models.generation.multilevel.states;

import org.rj.modelgen.bpmn.component.BpmnComponentLibrary;
import org.rj.modelgen.bpmn.component.globalvars.library.BpmnGlobalVariableLibrary;
import org.rj.modelgen.bpmn.component.synthetic.types.BpmnSyntheticTerminateWorkflowNode;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.bpmn.intrep.model.ElementNode;
import org.rj.modelgen.bpmn.intrep.model.ElementNodeInput;
import org.rj.modelgen.bpmn.models.generation.base.signals.BpmnGenerationSignals;
import org.rj.modelgen.bpmn.models.generation.multilevel.BpmnMultiLevelGenerationModel;
import org.rj.modelgen.bpmn.models.generation.multilevel.data.ImpactAnalysisResult;
import org.rj.modelgen.bpmn.intrep.model.snapshot.RenderBaseline;
import org.rj.modelgen.bpmn.models.generation.validation.PayloadVariable;
import org.rj.modelgen.bpmn.models.generation.validation.ValidateBpmnModel;
import org.rj.modelgen.llm.exception.LlmGenerationModelException;
import org.rj.modelgen.llm.intrep.IntermediateModelParser;
import org.rj.modelgen.llm.models.generation.multilevel.data.MultiLevelModelStandardPayloadData;
import org.rj.modelgen.llm.state.ModelInterfaceSignal;
import org.rj.modelgen.llm.state.ModelInterfaceState;
import org.rj.modelgen.llm.statemodel.signals.common.CommonStateInterface;
import org.rj.modelgen.llm.validation.beans.IntermediateModelValidationError;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;

import java.util.*;
import java.util.stream.Collectors;

import static org.rj.modelgen.bpmn.generation.BpmnConstants.SubProcessConfigConstants.EXPECTED_INLINE_SUBPROCESS_IDS;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.SubProcessConfigConstants.SUBPROCESS_ID;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.Validation.FULL_PROCESS;
import static org.rj.modelgen.bpmn.models.generation.base.context.BpmnPromptPlaceholders.DETAIL_MODEL_VALIDATION_ISSUES;
import static org.rj.modelgen.llm.models.generation.multilevel.data.MultiLevelModelStandardPayloadData.InitialValidations;
import static org.rj.modelgen.llm.models.generation.multilevel.data.MultiLevelModelStandardPayloadData.SerializedReverseRender;

public class ValidateBpmnLlmDetailLevelIntermediateModelResponse extends ModelInterfaceState implements CommonStateInterface {

    private static final Logger LOG = LoggerFactory.getLogger(ValidateBpmnLlmDetailLevelIntermediateModelResponse.class);
    private static final int MIN_MERGED_MODEL_RETRIES = 1;
    private final ValidateBpmnModel bpmnModelValidator;

    public ValidateBpmnLlmDetailLevelIntermediateModelResponse(BpmnGlobalVariableLibrary globalVariableLibrary, ValidateBpmnModel bpmnModelValidator) {
        super(ValidateBpmnLlmDetailLevelIntermediateModelResponse.class);
        this.bpmnModelValidator = bpmnModelValidator;
    }

    @Override
    public String getDescription() {
        return "Check output of the detail-level phase and determine whether to iterate or proceed to model generation";
    }

    @Override
    protected Mono<ModelInterfaceSignal> invokeAction(ModelInterfaceSignal modelInterfaceSignal) {

        final boolean isReverseRender = getPayload().hasData(SerializedReverseRender) && !getPayload().hasData(MultiLevelModelStandardPayloadData.DetailLevelModel);

        final Map<String, String> validationMessages = runValidation(isReverseRender);

        return isReverseRender
                ? handleExistingValidations(validationMessages)
                : handleGeneratedValidations(validationMessages);
    }

    private Map<String, String> runValidation(boolean isReverseRender) {
        final String content = isReverseRender ? getPayload().get(SerializedReverseRender).toString() : getPayload().get(MultiLevelModelStandardPayloadData.DetailLevelModel);

        if(content.isEmpty()) {
            throw new LlmGenerationModelException("No BPMN content to validate");
        }

        final var parser = new IntermediateModelParser<>(BpmnIntermediateModel.class);
        final var model = parser.parse(content).orElseThrow(e -> new LlmGenerationModelException(String.format(
                "Validate BPMN Detail Level Intermediate Model Response could not parse detail-level intermediate model: %s (content: %s)", e, content)));

        final Collection<PayloadVariable> processVarsRaw = getPayload().get(MultiLevelModelStandardPayloadData.ProcessVariables);
        final Set<PayloadVariable> startingPayload = processVarsRaw != null ? new HashSet<>(processVarsRaw) : new HashSet<>();
        final boolean isSubprocessDL = getModel().isSubModel();
        final RenderBaseline baseline = RenderBaseline.of(
                getPayload().get(MultiLevelModelStandardPayloadData.ReverseRenderSnapshot), getPayload().get(SerializedReverseRender));
        List<IntermediateModelValidationError> validations;
        try {
            validations = bpmnModelValidator.validate(model, startingPayload, isSubprocessDL, baseline);
        } catch (RuntimeException e) {
            // a model that could not be walked must not fail a generation that is otherwise finished
            if (!isMergedModelValidation()) throw e;
            LOG.warn("The merged model could not be validated", e);
            validations = List.of();
        }

        final Map<String, String> validationMessages = new LinkedHashMap<>();
        validations.stream().collect(Collectors.groupingBy(IntermediateModelValidationError::getLocation))
                .forEach((nodeName, nodeValidations) -> {
                    final var issuesList = new StringBuilder();
                    for (int i = 0; i < nodeValidations.size(); i++) {
                        issuesList.append(String.format("\n  %d. %s", i + 1, nodeValidations.get(i).getError()));
                    }
                    String message = String.format("Node Name: %s\n Issues to resolve:%s\n", nodeName, issuesList);
                    LOG.warn(message);
                    validationMessages.put(nodeName, message);
                });

        if (!isReverseRender) {
            appendMissingInlineSubprocessCallNodeIssues(model, validationMessages);
        }

        return validationMessages;
    }

    private void appendMissingInlineSubprocessCallNodeIssues(BpmnIntermediateModel model, Map<String, String> validationMessages) {
        final List<String> expectedInlineIds = resolveExpectedInlineSubprocessIds(model);
        if (expectedInlineIds.isEmpty()) return;

        final Set<String> presentCallNodeIds = model.getNodes().stream()
                .filter(ElementNode::isSubprocessCallNode)
                .map(node -> node.findInput(SUBPROCESS_ID).map(ElementNodeInput::getValue).orElse(null))
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());

        for (String spId : expectedInlineIds) {
            if (presentCallNodeIds.contains(spId)) continue;

            final String message = String.format("Node Name: %s\n Issues to resolve:\n  1. The main process must invoke subprocess '%s'. Add a node with elementType 'subprocessCallNode' whose 'subProcessId' input is '%s', connected inline in the flow with inbound and outbound connections.\n", FULL_PROCESS, spId, spId);
            validationMessages.put("subprocessCallNode:" + spId, message);
        }
    }

    private List<String> resolveExpectedInlineSubprocessIds(BpmnIntermediateModel model) {
        final Object plumbed = getPayload().getOrElse(EXPECTED_INLINE_SUBPROCESS_IDS, (Object) null);
        if (plumbed instanceof Collection<?> ids) {
            return ids.stream()
                    .map(String::valueOf)
                    .filter(id -> id != null && !id.isBlank())
                    .collect(Collectors.toList());
        }

        // Non-decomposed case: the model carries its own subModels inline
        return model.getSubModels().stream()
                .filter(sm -> sm.getSubProcessConfig() != null && !sm.isTriggeredByEvent())
                .map(sm -> sm.getSubProcessConfig().getSubProcessId())
                .filter(id -> id != null && !id.isBlank())
                .collect(Collectors.toList());
    }

    private Mono<ModelInterfaceSignal> handleExistingValidations(Map<String, String> validationsByNode) {
        if (validationsByNode.isEmpty()) {
            LOG.info("BPMN intermediate model has no validation issues");
            return outboundSignal(getSuccessSignalId())
                    .withPayloadData(InitialValidations, List.of())
                    .mono();
        }

        return outboundSignal(getSuccessSignalId())
                .withPayloadData(InitialValidations, validationsByNode.entrySet().stream()
                        .map(e -> initialValidationKey(e.getKey(), e.getValue()))
                        .collect(Collectors.toList()))
                .mono();
    }

    private static String initialValidationKey(String nodeId, String message) {
        return nodeId + "|" + message;
    }

    private boolean isMergedModelValidation() {
        return Boolean.TRUE.equals(getPayload().get(MultiLevelModelStandardPayloadData.MergedModelValidation));
    }

    private Mono<ModelInterfaceSignal> handleGeneratedValidations(Map<String, String> validationsByNode) {
        if (isMergedModelValidation()) {
            return handleMergedModelValidations(validationsByNode);
        }
        if (validationsByNode.isEmpty()) {
            LOG.info("BPMN detail-level intermediate model is valid, proceeding to next phase");
            return outboundSignal(getSuccessSignalId()).mono();
        }

        final List<String> initialBpmnValidations = Optional
                .<List<String>>ofNullable(getPayload().get(InitialValidations))
                .orElse(List.of());

        final Map<String, String> newValidationsByNode;
        final Map<String, String> preExisting;
        final BpmnIntermediateModel detailLevelModel = parseDetailLevelModel();

        if (initialBpmnValidations.isEmpty()) {
            newValidationsByNode = validationsByNode;
            preExisting = Map.of();
        } else {
            final Set<String> initialSet = new HashSet<>(initialBpmnValidations);
            // An existing message only counts as pre-existing if its node is unchanged; issues on a node the LLM touched are its own to fix.
            final RenderBaseline baseline = RenderBaseline.of(
                    getPayload().get(MultiLevelModelStandardPayloadData.ReverseRenderSnapshot), getPayload().get(SerializedReverseRender));
            newValidationsByNode = new LinkedHashMap<>();
            preExisting = new LinkedHashMap<>();
            validationsByNode.forEach((nodeId, message) -> {
                boolean previouslySeen = initialSet.contains(initialValidationKey(nodeId, message));
                if (isPreExistingIssue(previouslySeen, detailLevelModel, nodeId, baseline)) {
                    preExisting.put(nodeId, message);
                } else {
                    newValidationsByNode.put(nodeId, message);
                }
            });
        }

        if (newValidationsByNode.isEmpty()) {
            LOG.info("All BPMN validation issue(s) are in parts of the existing model that were not changed");
            reportPreExistingIssues(preExisting);
            return outboundSignal(getSuccessSignalId()).mono();
        }

        final List<String> detailLevelValidations = new ArrayList<>(newValidationsByNode.values());
        LOG.info("Found {} new BPMN validation issue(s). Returning to detail-level phase", detailLevelValidations.size());

        setupErrorNodeMasking(newValidationsByNode.keySet());

        return outboundSignal(BpmnGenerationSignals.IntermediateModelIsInvalid)
                .withPayloadData(DETAIL_MODEL_VALIDATION_ISSUES.getValue(), detailLevelValidations)
                .mono();
    }

    // A merged model gets the retries the mode leaves (the invocations allowed minus one), and at least one. Its validations do not count towards the invoke limit of the state, which would end the loop on another path than IntermediateModelIsValid.
    private Mono<ModelInterfaceSignal> handleMergedModelValidations(Map<String, String> validationsByNode) {
        resetInvokeCount();
        final int retriesDone = getPayload().get(MultiLevelModelStandardPayloadData.MergedModelRetries) instanceof Number n ? n.intValue() : 0;
        final int retriesAllowed = Math.max(MIN_MERGED_MODEL_RETRIES, (hasInvokeLimit() ? getInvokeLimit() : 1) - 1);
        if (validationsByNode.isEmpty() || retriesDone >= retriesAllowed) {
            if (!validationsByNode.isEmpty()) {
                LOG.warn("{} problem(s) of the merged model are left as they are after {} of {} retries.", validationsByNode.size(), retriesDone, retriesAllowed);
            } else {
                LOG.info("The merged BPMN model is valid, proceeding to next phase");
            }
            getPayload().remove(MultiLevelModelStandardPayloadData.MergedModelValidation);
            getPayload().remove(MultiLevelModelStandardPayloadData.MergedModelRetries);
            addSyntheticComponentsToMergedModel();
            return outboundSignal(BpmnGenerationSignals.IntermediateModelIsValid).mono();
        }

        LOG.info("Found {} problem(s) in the merged BPMN model. Returning to detail-level phase", validationsByNode.size());
        getPayload().put(MultiLevelModelStandardPayloadData.MergedModelRetries, retriesDone + 1);
        setupErrorNodeMasking(validationsByNode.keySet());
        return outboundSignal(BpmnGenerationSignals.IntermediateModelIsInvalid)
                .withPayloadData(DETAIL_MODEL_VALIDATION_ISSUES.getValue(), new ArrayList<>(validationsByNode.values()))
                .mono();
    }

    private void addSyntheticComponentsToMergedModel() {
        final BpmnIntermediateModel merged = parseDetailLevelModel();
        if (merged == null) return;
        BpmnSyntheticTerminateWorkflowNode.addTerminateWorkflowSubprocess(merged);
        getPayload().put(MultiLevelModelStandardPayloadData.DetailLevelModel, merged.serialize());
    }

    private void reportPreExistingIssues(Map<String, String> preExisting) {
        if (preExisting.isEmpty()) return;
        LOG.info("{} existing node(s) have validation issues that were not introduced by this change: {}", preExisting.size(), preExisting.keySet());
    }

    private BpmnIntermediateModel parseDetailLevelModel() {
        final String detailModel = getPayload().get(MultiLevelModelStandardPayloadData.DetailLevelModel);
        return new IntermediateModelParser<>(BpmnIntermediateModel.class).parse(detailModel).orElseDefault(null);
    }

    // An issue keyed by something other than a node (full_process, subprocessCallNode:SPn) can't have been touched node-wise, so having been seen before is enough.
    static boolean isPreExistingIssue(boolean previouslySeen, BpmnIntermediateModel model, String issueKey, RenderBaseline baseline) {
        return previouslySeen && findNode(model, issueKey).map(baseline::isUnchanged).orElse(true);
    }

    private static Optional<ElementNode> findNode(BpmnIntermediateModel model, String nodeId) {
        return model == null ? Optional.empty() : model.getAllNodesRecursive().filter(n -> nodeId.equals(n.getId())).findFirst();
    }

    private void setupErrorNodeMasking(Set<String> errorNodeIds) {
        final String detailModel = getPayload().get(MultiLevelModelStandardPayloadData.DetailLevelModel);
        if (detailModel == null || detailModel.isBlank()) return;
        if (errorNodeIds.isEmpty()) return;

        final var parser = new IntermediateModelParser<>(BpmnIntermediateModel.class);
        final var model = parser.parse(detailModel).orElse(null);
        if (model == null) return;

        if (errorNodeIds.contains(FULL_PROCESS)) {
            LOG.info("Process-level error IDs detected in {}; skipping scoped masking to include full model in retry", errorNodeIds);
            clearScopingData();
            return;
        }

        getPayload().put(MultiLevelModelStandardPayloadData.OriginalDetailLevelModel, detailModel);

        final var impact = new ImpactAnalysisResult(
                new ArrayList<>(errorNodeIds), false, List.of(),
                "Validation errors found in nodes: " + errorNodeIds);
        getPayload().put(MultiLevelModelStandardPayloadData.ImpactAnalysis, impact);

        List<ElementNode> errorNodes = model.getAllNodesRecursive()
                .filter(node -> errorNodeIds.contains(node.getId()))
                .collect(Collectors.toList());

        BpmnIntermediateModel scopedModel = new BpmnIntermediateModel();
        scopedModel.setNodes(errorNodes);
        getPayload().put(MultiLevelModelStandardPayloadData.ScopedDetailLevelModel, scopedModel.serialize());
        getPayload().put(MultiLevelModelStandardPayloadData.ImpactAnalysisMaskingInstructions, "Nodes with errors: " + errorNodeIds);

        LOG.info("Error masking set up for retry: {} error nodes identified out of {} total nodes", errorNodeIds.size(), model.getNodes().size());
    }

    private void clearScopingData() {
        getPayload().remove(MultiLevelModelStandardPayloadData.OriginalDetailLevelModel);
        getPayload().remove(MultiLevelModelStandardPayloadData.ImpactAnalysis);
        getPayload().remove(MultiLevelModelStandardPayloadData.ImpactAnalysisMaskingInstructions);
        getPayload().remove(MultiLevelModelStandardPayloadData.ScopedDetailLevelModel);
    }

}
