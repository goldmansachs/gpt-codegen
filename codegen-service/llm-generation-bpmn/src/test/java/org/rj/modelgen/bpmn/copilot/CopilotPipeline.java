package org.rj.modelgen.bpmn.copilot;

import org.camunda.bpm.model.bpmn.Bpmn;
import org.camunda.bpm.model.bpmn.BpmnModelInstance;
import org.rj.modelgen.bpmn.component.BpmnComponentLibrary;
import org.rj.modelgen.bpmn.component.globalvars.library.BpmnGlobalVariableLibrary;
import org.rj.modelgen.bpmn.generation.BpmnModelGenerationFunction;
import org.rj.modelgen.bpmn.generation.BpmnReverseRenderFunction;
import org.rj.modelgen.bpmn.generation.render.BasicBpmnModelGenerator;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.bpmn.models.generation.multilevel.data.ImpactAnalysisResult;
import org.rj.modelgen.bpmn.models.generation.multilevel.states.MergeScopedBpmnDetailLevelModel;
import org.rj.modelgen.bpmn.models.generation.multilevel.states.PrepareBpmnModelForRendering;
import org.rj.modelgen.bpmn.models.generation.validation.PayloadVariable;
import org.rj.modelgen.bpmn.models.generation.validation.ValidateBpmnModel;
import org.rj.modelgen.llm.models.generation.multilevel.data.MultiLevelModelStandardPayloadData;
import org.rj.modelgen.llm.state.ModelInterfacePayload;
import org.rj.modelgen.llm.state.ModelInterfaceSignal;
import org.rj.modelgen.llm.statemodel.signals.common.StandardSignals;
import org.rj.modelgen.llm.util.Util;
import org.rj.modelgen.llm.validation.beans.IntermediateModelValidationError;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.Namespaces.DEFAULT_NAMESPACE_URI;

/**
 * The copilot path without the LLM, in state-machine order: reverse render (records the snapshot), the LLM's scoped answer as
 * fixed JSON, MergeScopedBpmnDetailLevelModel, ValidateBpmnModel on the merged model (what DetailLevelBpmnIRModelValidation
 * runs), PrepareBpmnModelForRendering, then the render including RenderedModelCleanup and UnmodelledXmlMerger.
 */
final class CopilotPipeline {

    static final BpmnComponentLibrary LIBRARY = BpmnComponentLibrary.defaultLibrary();
    static final BpmnGlobalVariableLibrary GLOBALS = BpmnGlobalVariableLibrary.empty();

    record Outcome(BpmnIntermediateModel reverseRendered, BpmnIntermediateModel merged, List<IntermediateModelValidationError> mergedValidation,
                   BpmnIntermediateModel prepared, String xml, BpmnModelInstance rendered) { }

    private CopilotPipeline() {
    }

    static BpmnIntermediateModel reverseRender(String sourceXml) {
        var source = Bpmn.readModelFromStream(new ByteArrayInputStream(sourceXml.getBytes(StandardCharsets.UTF_8)));
        return new BpmnReverseRenderFunction(LIBRARY, GLOBALS, DEFAULT_NAMESPACE_URI).reverseRenderModelToIR(source, null, null).getValue();
    }

    static Outcome run(String sourceXml, String llmAnswer, ImpactAnalysisResult impact, Set<PayloadVariable> startingPayload) {
        BpmnIntermediateModel reverseRendered = reverseRender(sourceXml);

        var payload = new ModelInterfacePayload();
        payload.put(MultiLevelModelStandardPayloadData.SerializedReverseRender, reverseRendered.serialize());
        payload.put(MultiLevelModelStandardPayloadData.ReverseRenderSnapshot, reverseRendered.getReverseRenderSnapshot());
        payload.put(MultiLevelModelStandardPayloadData.DetailLevelModel, llmAnswer);
        payload.put(MultiLevelModelStandardPayloadData.ImpactAnalysis, impact);
        var signal = new ModelInterfaceSignal(StandardSignals.SUCCESS);
        signal.setPayload(payload);

        new MergeScopedBpmnDetailLevelModel().invoke(signal).block();
        BpmnIntermediateModel merged = Util.deserializeOrThrow(payload.<String>get(MultiLevelModelStandardPayloadData.DetailLevelModel.toString()), BpmnIntermediateModel.class);
        List<IntermediateModelValidationError> validation = new ValidateBpmnModel(LIBRARY, GLOBALS).validate(merged, startingPayload);

        var prepare = new PrepareBpmnModelForRendering(GLOBALS) {
            @Override
            protected BpmnComponentLibrary getComponentLibrary() {
                return LIBRARY;
            }
        };
        prepare.invoke(signal).block();
        assertNull(prepare.getLastError(), "PrepareBpmnModelForRendering failed");
        BpmnIntermediateModel prepared = Util.deserializeOrThrow(payload.<String>get(MultiLevelModelStandardPayloadData.DetailLevelModel.toString()), BpmnIntermediateModel.class);

        BpmnModelInstance rendered = new BpmnModelGenerationFunction(new BasicBpmnModelGenerator())
                .generateModel(prepared, LIBRARY, null, reverseRendered.getReverseRenderSnapshot()).getValue();
        String xml = Bpmn.convertToString(rendered);
        return new Outcome(reverseRendered, merged, validation, prepared, xml,
                Bpmn.readModelFromStream(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8))));
    }

    /** The reverse-rendered JSON of the given nodes, i.e. what the LLM would echo back for them. */
    static String echo(BpmnIntermediateModel reverseRendered, Consumer<BpmnIntermediateModel> edit, String... nodeIds) {
        BpmnIntermediateModel copy = Util.deserializeOrThrow(reverseRendered.serialize(), BpmnIntermediateModel.class);
        edit.accept(copy);
        Set<String> keep = Set.of(nodeIds);
        copy.setNodes(new ArrayList<>(copy.getNodes().stream().filter(n -> keep.contains(n.getId())).toList()));
        copy.setSubModels(new ArrayList<>());
        return copy.serialize();
    }
}
