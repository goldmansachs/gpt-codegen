package org.rj.modelgen.bpmn.models.generation.multilevel.states;

import org.junit.jupiter.api.Test;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.bpmn.intrep.model.ElementNode;
import org.rj.modelgen.bpmn.intrep.model.snapshot.BpmnReverseRenderSnapshot;
import org.rj.modelgen.bpmn.intrep.model.snapshot.RenderBaseline;
import org.rj.modelgen.llm.util.Util;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.Validation.FULL_PROCESS;
import static org.rj.modelgen.bpmn.models.generation.multilevel.states.ValidateBpmnLlmDetailLevelIntermediateModelResponse.isPreExistingIssue;

class ExistingIssueClassificationTest {

    private static BpmnIntermediateModel model(String untouchedName) {
        BpmnIntermediateModel model = new BpmnIntermediateModel();
        model.setNodes(new ArrayList<>(List.of(new ElementNode("Untouched", untouchedName, "serviceTask"))));
        model.setSubModels(new ArrayList<>());
        return model;
    }

    private static RenderBaseline baseline() {
        BpmnReverseRenderSnapshot snapshot = new BpmnReverseRenderSnapshot();
        snapshot.getOrCreateNode("Untouched").setElementType("serviceTask");
        return RenderBaseline.of(snapshot, Util.serializeOrThrow(model("Untouched")));
    }

    @Test
    void aProcessLevelIssueTheCanvasAlreadyHadIsNotNew() {
        assertTrue(isPreExistingIssue(true, model("Untouched"), FULL_PROCESS, baseline()),
                "full_process matches no node, so having been seen before must be enough");
    }

    @Test
    void aProcessLevelIssueNeverSeenBeforeIsNew() {
        assertFalse(isPreExistingIssue(false, model("Untouched"), FULL_PROCESS, baseline()));
        assertFalse(isPreExistingIssue(false, model("Untouched"), "subprocessCallNode:SP1", baseline()));
    }

    @Test
    void aNodeIssueIsExistingOnlyWhileTheNodeIsUnchanged() {
        assertTrue(isPreExistingIssue(true, model("Untouched"), "Untouched", baseline()));
        assertFalse(isPreExistingIssue(true, model("Renamed"), "Untouched", baseline()), "an issue on a node the LLM touched is its own to fix");
    }
}
