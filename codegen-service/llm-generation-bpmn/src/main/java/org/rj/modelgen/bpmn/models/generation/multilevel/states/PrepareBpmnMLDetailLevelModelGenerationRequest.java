package org.rj.modelgen.bpmn.models.generation.multilevel.states;

import org.rj.modelgen.bpmn.component.globalvars.library.BpmnGlobalVariableLibrary;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.bpmn.intrep.model.ElementNode;
import org.rj.modelgen.bpmn.models.generation.base.context.BpmnPromptPlaceholders;
import org.rj.modelgen.bpmn.models.generation.multilevel.data.ImpactAnalysisResult;
import org.rj.modelgen.llm.component.ComponentLibrary;
import org.rj.modelgen.llm.context.Context;
import org.rj.modelgen.llm.intrep.IntermediateModelParser;
import org.rj.modelgen.llm.models.generation.multilevel.data.MultiLevelModelStandardPayloadData;
import org.rj.modelgen.llm.models.generation.multilevel.states.PrepareAndSubmitMLRequestForLevelParams;
import org.rj.modelgen.llm.prompt.PromptSubstitution;
import org.rj.modelgen.llm.prompt.StandardPromptPlaceholders;
import org.rj.modelgen.llm.schema.ModelSchema;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;


public class PrepareBpmnMLDetailLevelModelGenerationRequest<TComponentLibrary extends ComponentLibrary<?>>
        extends PrepareBpmnMLModelGenerationRequest<TComponentLibrary> {

    private static final Logger LOG = LoggerFactory.getLogger(PrepareBpmnMLDetailLevelModelGenerationRequest.class);

    public PrepareBpmnMLDetailLevelModelGenerationRequest(PrepareAndSubmitMLRequestForLevelParams<?, ?, TComponentLibrary, ?, ?, ?> params, BpmnGlobalVariableLibrary globalVariableLibrary) {
        super(params, globalVariableLibrary);
    }

    @Override
    protected List<PromptSubstitution> generateAdditionalPromptSubstitutions(ModelSchema modelSchema, Context context, String request) {
        final var substitutions = new ArrayList<>(super.generateAdditionalPromptSubstitutions(modelSchema, context, request));
        final boolean isCopilotMode = getPayload().hasData(MultiLevelModelStandardPayloadData.SerializedReverseRender.toString());

        // Apply copilot scoping before prompt generation (parse impact analysis, trim, mask)
        if (isCopilotMode) {
            prepareImpactAnalysisScoping();

            // Override component library with the full unfiltered library
            substitutions.add(new PromptSubstitution(StandardPromptPlaceholders.COMPONENT_LIBRARY, getComponentLibrary().defaultSerialize()));
            
            // Provide all global variables (in normal mode, this is filtered to those used in the HL model)
            substitutions.add(new PromptSubstitution(BpmnPromptPlaceholders.GLOBAL_VARIABLES_USED_IN_HL_MODEL, getGlobalVariableLibrary().defaultSerialize()));
        }


        addPayloadSubstitutionIfPresent(substitutions, MultiLevelModelStandardPayloadData.ScopedDetailLevelModel);
        addPayloadSubstitutionIfPresent(substitutions, MultiLevelModelStandardPayloadData.ImpactAnalysisMaskingInstructions);

        return substitutions;
    }

    private void addPayloadSubstitutionIfPresent(List<PromptSubstitution> substitutions, MultiLevelModelStandardPayloadData key) {
        final String value = getPayload().getOrElse(key, (String) null);
        if (value != null && !value.isBlank()) {
            substitutions.add(new PromptSubstitution(key.toString(), value));
        }
    }

    private void prepareImpactAnalysisScoping() {
        final String existingOriginal = getPayload().getOrElse(MultiLevelModelStandardPayloadData.OriginalDetailLevelModel, (String) null);
        if (existingOriginal != null && !existingOriginal.isBlank()) {
            return;
        }

        final ImpactAnalysisResult impact = getPayload().getOrElse(MultiLevelModelStandardPayloadData.ImpactAnalysis, (ImpactAnalysisResult) null);
        if (impact == null) {
            return; // No impact analysis, use standard (unscoped) copilot generation
        }

        final String serializedReverseRender = getPayload().getOrElse(MultiLevelModelStandardPayloadData.SerializedReverseRender, (String) null);
        if (serializedReverseRender == null || serializedReverseRender.isBlank()) {
            LOG.debug("No serialized reverse render available, skipping copilot scoping.");
            return;
        }

        // Parse the full model
        final var parser = new IntermediateModelParser<>(BpmnIntermediateModel.class);
        final var model = parser.parse(serializedReverseRender).orElseDefault(null);
        if (model == null) {
            LOG.warn("Failed to parse existing model, skipping copilot scoping.");
            return;
        }

        final Set<String> affectedIds = impact.allImpactedIds();
        if (affectedIds.isEmpty()) {
            LOG.info("Impact analysis found no affected nodes, skipping scoping.");
            return;
        }

        // Filter to only affected nodes + processConfig + subprocess
        List<ElementNode> mainAffected = model.getNodes().stream()
                .filter(node -> affectedIds.contains(node.getId()))
                .toList();

        BpmnIntermediateModel trimmedModel = new BpmnIntermediateModel();
        trimmedModel.setNodes(new ArrayList<>(mainAffected));

        if (model.hasSubModels()) {
            List<BpmnIntermediateModel> trimmedSubs = new ArrayList<>();
            for (BpmnIntermediateModel sub : model.getSubModels()) {
                List<ElementNode> subAffected = sub.getNodes().stream()
                        .filter(node -> affectedIds.contains(node.getId()))
                        .toList();
                if (!subAffected.isEmpty()) {
                    BpmnIntermediateModel trimmedSub = new BpmnIntermediateModel();
                    trimmedSub.setSubProcessConfig(sub.getSubProcessConfig());
                    trimmedSub.setNodes(new ArrayList<>(subAffected));
                    trimmedSubs.add(trimmedSub);
                }
            }
            if (!trimmedSubs.isEmpty()) {
                trimmedModel.setSubModels(trimmedSubs);
            }
        }

        LOG.info("Copilot scoping: {} main affected node(s), {} subprocess(es) with affected nodes.",
                mainAffected.size(), trimmedModel.getSubModels().size());

        getPayload().put(MultiLevelModelStandardPayloadData.ScopedDetailLevelModel, trimmedModel.serialize());

        // Build and store masking instructions
        getPayload().put(MultiLevelModelStandardPayloadData.ImpactAnalysisMaskingInstructions, buildTrimmedModelInstructions(impact));
    }


    private static String buildTrimmedModelInstructions(ImpactAnalysisResult impact) {
        StringBuilder sb = new StringBuilder();

        if (impact.getRemoveNodeIds() != null && !impact.getRemoveNodeIds().isEmpty()) {
            sb.append("Nodes to remove: ").append(impact.getRemoveNodeIds())
              .append("\nThese nodes must be deleted and must NOT be included in your response. ")
              .append("Update connections of their neighbors to bypass removed nodes and ensure no connections reference a removed node ID.\n");
        }
        if (impact.isAddNodes()) {
            sb.append("New nodes may need to be added to satisfy the request.\n");
        }
        sb.append("Reasoning: ").append(impact.getReasoning());
        return sb.toString();
    }
}
