package org.rj.modelgen.bpmn.generation;

import org.camunda.bpm.model.bpmn.BpmnModelInstance;
import org.rj.modelgen.bpmn.component.BpmnComponentLibrary;
import org.rj.modelgen.bpmn.generation.render.BasicBpmnModelGenerator;
import org.rj.modelgen.bpmn.generation.render.BpmnOriginalCanvas;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.bpmn.intrep.model.snapshot.BpmnReverseRenderSnapshot;
import org.rj.modelgen.bpmn.models.generation.multilevel.BpmnMultiLevelGenerationModel;
import org.rj.modelgen.llm.generation.ModelGenerationFunction;
import org.rj.modelgen.llm.state.ModelInterfaceStateMachine;
import org.rj.modelgen.llm.util.Result;

public class BpmnModelGenerationFunction implements ModelGenerationFunction<BpmnIntermediateModel, BpmnModelInstance> {
    final BasicBpmnModelGenerator modelGenerator;

    public BpmnModelGenerationFunction() {
        this.modelGenerator = new BasicBpmnModelGenerator();
    }

    public BpmnModelGenerationFunction(BasicBpmnModelGenerator modelGenerator) {
        this.modelGenerator = modelGenerator;
    }

    @Override
    public Result<BpmnModelInstance, String> generateModel(BpmnIntermediateModel intermediateModel, ModelInterfaceStateMachine executionModel) {
        return modelGenerator.generateModel(intermediateModel, ((BpmnMultiLevelGenerationModel) executionModel).getComponentLibrary());
    }

    public Result<BpmnModelInstance, String> generateModel(BpmnIntermediateModel intermediateModel, BpmnComponentLibrary componentLibrary, BpmnOriginalCanvas canvas, BpmnReverseRenderSnapshot snapshot) {
        return modelGenerator.generateModel(intermediateModel, componentLibrary, canvas, snapshot);
    }
}
