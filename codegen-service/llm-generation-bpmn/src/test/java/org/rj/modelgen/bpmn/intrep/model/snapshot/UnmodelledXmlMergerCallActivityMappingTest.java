package org.rj.modelgen.bpmn.intrep.model.snapshot;

import org.camunda.bpm.model.bpmn.Bpmn;
import org.camunda.bpm.model.bpmn.BpmnModelInstance;
import org.camunda.bpm.model.bpmn.instance.CallActivity;
import org.camunda.bpm.model.bpmn.instance.ExtensionElements;
import org.camunda.bpm.model.xml.instance.DomElement;
import org.junit.jupiter.api.Test;
import org.rj.modelgen.bpmn.component.BpmnComponentLibrary;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.bpmn.intrep.model.ElementNode;
import org.rj.modelgen.bpmn.intrep.model.ElementNodeInput;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class UnmodelledXmlMergerCallActivityMappingTest {

    private static final String ACTIVITI_NS = "http://activiti.org/bpmn";
    private static final String CALL_ACTIVITY_ID = "CallActivity_1";

    private static BpmnModelInstance callActivityWithMappings(boolean withCustomMarker, boolean swapOrder) {
        BpmnModelInstance model = Bpmn.createExecutableProcess("P").startEvent().callActivity(CALL_ACTIVITY_ID).endEvent().done();
        CallActivity task = model.getModelElementById(CALL_ACTIVITY_ID);
        ExtensionElements extensionElements = model.newInstance(ExtensionElements.class);
        task.setExtensionElements(extensionElements);
        DomElement extRoot = extensionElements.getDomElement();

        DomElement inA = extRoot.getDocument().createElement(ACTIVITI_NS, "in");
        inA.setAttribute("source", "varA");
        inA.setAttribute("target", "varX");
        if (withCustomMarker) inA.setAttribute("customId", "orig-A");

        DomElement inB = extRoot.getDocument().createElement(ACTIVITI_NS, "in");
        inB.setAttribute("source", "varB");
        inB.setAttribute("target", "varX");
        if (withCustomMarker) inB.setAttribute("customId", "orig-B");

        if (swapOrder) {
            extRoot.appendChild(inB);
            extRoot.appendChild(inA);
        } else {
            extRoot.appendChild(inA);
            extRoot.appendChild(inB);
        }
        return model;
    }

    private static BpmnIntermediateModel modelWithCallActivity() {
        BpmnIntermediateModel model = new BpmnIntermediateModel();
        model.setNodes(new ArrayList<>(List.of(new ElementNode(CALL_ACTIVITY_ID, "Call Activity", "callActivity"))));
        return model;
    }

    @Test
    void mergeMatchesEachInMappingToItsOwnCounterpartBySourceNotJustTarget() {
        BpmnIntermediateModel model = modelWithCallActivity();

        BpmnModelInstance original = callActivityWithMappings(true, false);
        BpmnReverseRenderSnapshot snapshot = ReverseRenderSnapshotRecorder.record(original, model);

        // No customId (not in the DL schema) and mappings reordered, so a target-only match would mispair them.
        BpmnModelInstance rendered = callActivityWithMappings(false, true);

        new UnmodelledXmlMerger(snapshot, BpmnComponentLibrary.defaultLibrary()).merge(rendered, model);

        CallActivity task = rendered.getModelElementById(CALL_ACTIVITY_ID);
        List<DomElement> inElements = task.getExtensionElements().getDomElement().getChildElementsByNameNs(ACTIVITI_NS, "in");
        assertEquals(2, inElements.size());

        DomElement mergedA = inElements.stream().filter(e -> "varA".equals(e.getAttribute("source"))).findFirst().orElse(null);
        DomElement mergedB = inElements.stream().filter(e -> "varB".equals(e.getAttribute("source"))).findFirst().orElse(null);
        assertNotNull(mergedA);
        assertNotNull(mergedB);
        assertEquals("orig-A", mergedA.getAttribute("customId"), "the source=varA mapping must recover its own unmanaged attribute, not the other mapping's");
        assertEquals("orig-B", mergedB.getAttribute("customId"), "the source=varB mapping must recover its own unmanaged attribute, not the other mapping's");
    }

    @Test
    void removingAllMappingsStaysRemovedWhenForwardRenderingOmitsExtensionElementsEntirely() {
        BpmnIntermediateModel recordedModel = modelWithCallActivity();
        recordedModel.getNodes().get(0).setInputs(new ArrayList<>(List.of(marker("before"))));

        BpmnModelInstance original = callActivityWithMappings(true, false);
        BpmnReverseRenderSnapshot snapshot = ReverseRenderSnapshotRecorder.record(original, recordedModel);

        // The differing marker input makes the node "changed", as the LLM removing every mapping would.
        BpmnIntermediateModel currentModel = modelWithCallActivity();
        currentModel.getNodes().get(0).setInputs(new ArrayList<>(List.of(marker("after"))));

        BpmnModelInstance rendered = Bpmn.createExecutableProcess("P").startEvent().callActivity(CALL_ACTIVITY_ID).endEvent().done();

        new UnmodelledXmlMerger(snapshot, BpmnComponentLibrary.defaultLibrary()).merge(rendered, currentModel);

        CallActivity task = rendered.getModelElementById(CALL_ACTIVITY_ID);
        assertNull(task.getExtensionElements(), "a genuine removal reported by the copilot must not be silently restored from source");
    }

    private static ElementNodeInput marker(String value) {
        ElementNodeInput input = new ElementNodeInput();
        input.setName("marker");
        input.setValue(value);
        return input;
    }
}
