package org.rj.modelgen.bpmn.intrep.model.snapshot;

import org.camunda.bpm.model.bpmn.Bpmn;
import org.camunda.bpm.model.bpmn.BpmnModelInstance;
import org.camunda.bpm.model.bpmn.instance.ExtensionElements;
import org.camunda.bpm.model.bpmn.instance.ServiceTask;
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

// Standard Camunda 7 binds camunda: to camunda.org, while some BPMN modelers bind it to activiti.org.
class UnmodelledXmlMergerCamundaNamespaceTest {

    private static final String CAMUNDA_NS = "http://camunda.org/schema/1.0/bpmn";
    private static final String SERVICE_TASK_ID = "ServiceTask_1";

    private static BpmnModelInstance serviceTaskWithAsyncRetryAndListener() {
        // Name must match modelWithServiceTask()'s node, as a real reverse render of an unchanged node would.
        BpmnModelInstance model = Bpmn.createExecutableProcess("P").startEvent().serviceTask(SERVICE_TASK_ID).name("Prepare batch").endEvent().done();
        ServiceTask task = model.getModelElementById(SERVICE_TASK_ID);
        task.getDomElement().setAttribute(CAMUNDA_NS, "async", "true");

        ExtensionElements extensionElements = model.newInstance(ExtensionElements.class);
        task.setExtensionElements(extensionElements);
        DomElement extRoot = extensionElements.getDomElement();

        DomElement retry = extRoot.getDocument().createElement(CAMUNDA_NS, "failedJobRetryTimeCycle");
        retry.setTextContent("R5/PT1M");
        extRoot.appendChild(retry);

        DomElement listener = extRoot.getDocument().createElement(CAMUNDA_NS, "executionListener");
        listener.setAttribute("event", "start");
        listener.setAttribute("class", "com.example.StartListener");
        extRoot.appendChild(listener);

        return model;
    }

    private static BpmnIntermediateModel modelWithServiceTask() {
        ElementNode node = new ElementNode(SERVICE_TASK_ID, "Prepare batch", "serviceTask");
        ElementNodeInput marker = new ElementNodeInput();
        marker.setName("marker");
        marker.setValue("same");
        node.setInputs(new ArrayList<>(List.of(marker)));

        BpmnIntermediateModel model = new BpmnIntermediateModel();
        model.setNodes(new ArrayList<>(List.of(node)));
        return model;
    }

    @Test
    void untouchedNodeInStandardCamundaNamespaceKeepsAsyncRetryAndSingleListener() {
        // Recording and merging against the same model is what makes the node untouched.
        BpmnIntermediateModel model = modelWithServiceTask();

        BpmnModelInstance original = serviceTaskWithAsyncRetryAndListener();
        BpmnReverseRenderSnapshot snapshot = ReverseRenderSnapshotRecorder.record(original, model);

        // Forward rendering only reads the activiti namespace, so it emits no async/retry/listener for this task.
        BpmnModelInstance rendered = Bpmn.createExecutableProcess("P").startEvent().serviceTask(SERVICE_TASK_ID).endEvent().done();

        new UnmodelledXmlMerger(snapshot, BpmnComponentLibrary.defaultLibrary()).merge(rendered, model);

        ServiceTask task = rendered.getModelElementById(SERVICE_TASK_ID);
        assertEquals("true", task.getDomElement().getAttribute(CAMUNDA_NS, "async"),
                "an untouched node's async flag must round-trip even from the standard Camunda namespace");

        assertNotNull(task.getExtensionElements(), "the extension content must be restored");
        List<DomElement> retries = task.getExtensionElements().getDomElement().getChildElementsByNameNs(CAMUNDA_NS, "failedJobRetryTimeCycle");
        assertEquals(1, retries.size(), "the retry cycle must be restored, since retry rendering is gated on async");

        List<DomElement> listeners = task.getExtensionElements().getDomElement().getChildElementsByNameNs(CAMUNDA_NS, "executionListener");
        assertEquals(1, listeners.size(), "the listener must not be duplicated");
    }
}
