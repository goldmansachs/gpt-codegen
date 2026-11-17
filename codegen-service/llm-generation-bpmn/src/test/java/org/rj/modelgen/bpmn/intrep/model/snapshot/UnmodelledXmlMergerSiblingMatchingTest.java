package org.rj.modelgen.bpmn.intrep.model.snapshot;

import org.camunda.bpm.model.bpmn.Bpmn;
import org.camunda.bpm.model.bpmn.BpmnModelInstance;
import org.camunda.bpm.model.bpmn.instance.ExtensionElements;
import org.camunda.bpm.model.bpmn.instance.UserTask;
import org.camunda.bpm.model.xml.instance.DomElement;
import org.junit.jupiter.api.Test;
import org.rj.modelgen.bpmn.component.BpmnComponentLibrary;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.bpmn.intrep.model.ElementNode;
import org.rj.modelgen.bpmn.intrep.model.ElementNodeInput;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class UnmodelledXmlMergerSiblingMatchingTest {

    private static final String EXT_NS = "http://example.com/ext";
    private static final String TASK_ID = "UserTask_1";

    private static BpmnModelInstance processWithSettings() {
        BpmnModelInstance model = Bpmn.createExecutableProcess("P").startEvent().userTask(TASK_ID).endEvent().done();
        UserTask task = model.getModelElementById(TASK_ID);
        ExtensionElements extensionElements = model.newInstance(ExtensionElements.class);
        task.setExtensionElements(extensionElements);
        DomElement settings = model.getDocument().createElement(EXT_NS, "settings");
        for (String environment : List.of("DEV", "QA")) {
            DomElement entry = model.getDocument().createElement(EXT_NS, "environment");
            entry.setAttribute("environment", environment);
            entry.setAttribute("mode", "NO_NOTIFICATION_" + environment);
            settings.appendChild(entry);
        }
        extensionElements.getDomElement().appendChild(settings);
        return model;
    }

    private static List<String> entries(BpmnModelInstance model) {
        UserTask task = model.getModelElementById(TASK_ID);
        List<String> found = new ArrayList<>();
        for (DomElement child : task.getExtensionElements().getDomElement().getChildElements()) {
            for (DomElement entry : child.getChildElements()) {
                found.add(entry.getAttribute("environment") + "=" + entry.getAttribute("mode"));
            }
        }
        return found;
    }

    @Test
    void siblingsWithTheSameNameAndNoIdentityKeepTheirOwnValuesOnAnUnchangedNode() {
        ElementNodeInput marker = new ElementNodeInput();
        marker.setName("marker");
        marker.setValue("same");
        ElementNode node = new ElementNode(TASK_ID, TASK_ID, "userTask");
        node.setInputs(new ArrayList<>(List.of(marker)));
        BpmnIntermediateModel model = new BpmnIntermediateModel();
        model.setNodes(new ArrayList<>(List.of(node)));
        BpmnReverseRenderSnapshot snapshot = ReverseRenderSnapshotRecorder.record(processWithSettings(), model);

        BpmnModelInstance rendered = processWithSettings();
        new UnmodelledXmlMerger(snapshot, BpmnComponentLibrary.defaultLibrary()).merge(rendered, model);

        Bpmn.convertToString(rendered);
        assertEquals(List.of("DEV=NO_NOTIFICATION_DEV", "QA=NO_NOTIFICATION_QA"), entries(rendered));
    }
}
