package org.rj.modelgen.bpmn.models.generation.multilevel;

import org.junit.jupiter.api.Test;
import org.rj.modelgen.bpmn.models.generation.base.signals.BpmnGenerationSignals;
import org.rj.modelgen.bpmn.models.generation.common.BpmnAdditionalModelStates;
import org.rj.modelgen.llm.model.ModelInterface;
import org.rj.modelgen.llm.models.generation.multilevel.MultiLevelGenerationModelStates;
import org.rj.modelgen.llm.state.ModelInterfaceTransitionRule;
import org.rj.modelgen.llm.statemodel.signals.common.StandardSignals;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BpmnMultiLevelGenerationModelWiringTest {

    private static final Set<ModelInterfaceTransitionRule.Reference> EDGES =
            BpmnMultiLevelGenerationModel.create(new ModelInterface(null) {}, BpmnMultiLevelGenerationModel.defaultOptions()).getLayoutInfo();

    private static boolean hasEdge(Object from, Object signal, Object to) {
        return EDGES.stream().anyMatch(edge -> edge.getCurrentStateId().equals(from.toString())
                && edge.getOutputSignalId().equals(signal.toString())
                && edge.getNextStateId().equals(to.toString()));
    }

    @Test
    void theSanitizingPrePassContinuesToPreProcessing() {
        assertTrue(hasEdge(MultiLevelGenerationModelStates.SanitizingPrePass, StandardSignals.SUCCESS, MultiLevelGenerationModelStates.PreProcessing));
        assertTrue(hasEdge(MultiLevelGenerationModelStates.SanitizingPrePass, StandardSignals.SKIPPED, MultiLevelGenerationModelStates.PreProcessing));
    }

    @Test
    void aCopilotEditGoesStraightToDetailLevelGenerationWithoutDecomposition() {
        assertTrue(hasEdge(BpmnAdditionalModelStates.InsertSyntheticComponents, BpmnGenerationSignals.CopilotEditRequired, BpmnAdditionalModelStates.InitialBpmnDetailLevelValidation));
        assertFalse(EDGES.stream().anyMatch(edge -> edge.getCurrentStateId().equals(BpmnAdditionalModelStates.InsertSyntheticComponents.toString())
                && edge.getNextStateId().equals(MultiLevelGenerationModelStates.GenerateReverseRenderSubproblems.toString())));
        assertFalse(EDGES.stream().anyMatch(edge -> edge.getCurrentStateId().equals("EvaluateSubproblemImpact") || edge.getNextStateId().equals("EvaluateSubproblemImpact")));
    }
}
