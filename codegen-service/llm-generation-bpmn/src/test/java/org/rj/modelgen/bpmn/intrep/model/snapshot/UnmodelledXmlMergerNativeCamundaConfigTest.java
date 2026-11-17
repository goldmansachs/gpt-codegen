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
import static org.junit.jupiter.api.Assertions.assertNotNull;

class UnmodelledXmlMergerNativeCamundaConfigTest {

    private static final String CAMUNDA_NS = "http://camunda.org/schema/1.0/bpmn";
    private static final String TASK_ID = "UserTask_1";

    private static BpmnModelInstance userTaskWithNativeCamundaConfig(String candidateGroups) {
        BpmnModelInstance model = Bpmn.createExecutableProcess("P").startEvent().userTask(TASK_ID).endEvent().done();
        UserTask task = model.getModelElementById(TASK_ID);
        task.getDomElement().setAttribute(CAMUNDA_NS, "candidateGroups", candidateGroups);
        task.getDomElement().setAttribute(CAMUNDA_NS, "formKey", "embedded:app:forms/review.html");

        ExtensionElements extensionElements = model.newInstance(ExtensionElements.class);
        task.setExtensionElements(extensionElements);
        DomElement extRoot = extensionElements.getDomElement();
        DomElement taskListener = extRoot.getDocument().createElement(CAMUNDA_NS, "taskListener");
        taskListener.setAttribute("event", "create");
        taskListener.setAttribute("delegateExpression", "${myTaskListener}");
        extRoot.appendChild(taskListener);

        return model;
    }

    private static BpmnIntermediateModel modelWithUserTask(String markerValue) {
        ElementNode node = new ElementNode(TASK_ID, "Review", "userTask");
        ElementNodeInput marker = new ElementNodeInput();
        marker.setName("marker");
        marker.setValue(markerValue);
        node.setInputs(new ArrayList<>(List.of(marker)));

        BpmnIntermediateModel model = new BpmnIntermediateModel();
        model.setNodes(new ArrayList<>(List.of(node)));
        return model;
    }

    @Test
    void nativeCamundaConfigSurvivesOnATouchedNode() {
        BpmnIntermediateModel model = modelWithUserTask("before");
        BpmnModelInstance original = userTaskWithNativeCamundaConfig("reviewers");
        BpmnReverseRenderSnapshot snapshot = ReverseRenderSnapshotRecorder.record(original, model);

        model.getNodes().get(0).getInputs().get(0).setValue("after");
        BpmnModelInstance rendered = Bpmn.createExecutableProcess("P").startEvent().userTask(TASK_ID).endEvent().done();

        new UnmodelledXmlMerger(snapshot, BpmnComponentLibrary.defaultLibrary()).merge(rendered, model);

        UserTask task = rendered.getModelElementById(TASK_ID);
        assertEquals("reviewers", task.getDomElement().getAttribute(CAMUNDA_NS, "candidateGroups"),
                "native Camunda config this library never renders must survive editing an unrelated input");
        assertEquals("embedded:app:forms/review.html", task.getDomElement().getAttribute(CAMUNDA_NS, "formKey"));

        assertNotNull(task.getExtensionElements());
        List<DomElement> listeners = task.getExtensionElements().getDomElement().getChildElementsByNameNs(CAMUNDA_NS, "taskListener");
        assertEquals(1, listeners.size(), "a taskListener (as opposed to this library's own executionListener) must be preserved");
    }

    @Test
    void nativeCamundaConfigKeepsItsOwnNamespaceEvenWhenTheDocumentsCamundaPrefixPointsElsewhere() {
        BpmnIntermediateModel model = modelWithUserTask("before");
        BpmnModelInstance original = userTaskWithNativeCamundaConfig("reviewers");
        BpmnReverseRenderSnapshot snapshot = ReverseRenderSnapshotRecorder.record(original, model);

        model.getNodes().get(0).getInputs().get(0).setValue("after");
        BpmnModelInstance rendered = Bpmn.createExecutableProcess("P").startEvent().userTask(TASK_ID).endEvent().done();
        // Mimics this library's async/executionListener rendering, which binds camunda: to activiti.org document-wide.
        rendered.getDefinitions().getDomElement().registerNamespace("camunda", "http://activiti.org/bpmn");

        new UnmodelledXmlMerger(snapshot, BpmnComponentLibrary.defaultLibrary()).merge(rendered, model);

        UserTask task = rendered.getModelElementById(TASK_ID);
        assertEquals("reviewers", task.getDomElement().getAttribute(CAMUNDA_NS, "candidateGroups"),
                "a native Camunda attribute must round-trip in its own source namespace regardless of which "
                        + "equivalent namespace the document's camunda: prefix happens to be bound to");
    }
}
