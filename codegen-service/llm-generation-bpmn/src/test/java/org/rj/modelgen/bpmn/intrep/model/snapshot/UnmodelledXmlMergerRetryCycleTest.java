package org.rj.modelgen.bpmn.intrep.model.snapshot;

import org.camunda.bpm.model.bpmn.Bpmn;
import org.camunda.bpm.model.bpmn.BpmnModelInstance;
import org.camunda.bpm.model.bpmn.instance.ExtensionElements;
import org.camunda.bpm.model.bpmn.instance.ServiceTask;
import org.camunda.bpm.model.xml.instance.DomElement;
import org.junit.jupiter.api.Test;
import org.rj.modelgen.bpmn.component.BpmnComponent;
import org.rj.modelgen.bpmn.component.BpmnComponentLibrary;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.bpmn.intrep.model.ElementNode;
import org.rj.modelgen.bpmn.intrep.model.ElementNodeInput;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

class UnmodelledXmlMergerRetryCycleTest {

    private static final String FOX_NS = "http://www.camunda.com/fox";
    private static final String CAMUNDA_NS = "http://camunda.org/schema/1.0/bpmn";
    private static final String ACTIVITI_NS = "http://activiti.org/bpmn";
    private static final String TASK_ID = "ServiceTask_1";
    private static final String ELEMENT = "failedJobRetryTimeCycle";

    // Declares retryCycle without an alias, as a downstream library may.
    private static BpmnComponentLibrary libraryWithoutAlias() {
        BpmnComponent component = new BpmnComponent();
        component.setName("serviceTask");
        component.setRequiredInputs(List.of(new BpmnComponent.InputVariable("retryCycle", "retry cycle")));
        return new BpmnComponentLibrary(List.of(component));
    }

    private static BpmnModelInstance withRetryElement(String namespace, String value) {
        BpmnModelInstance model = Bpmn.createExecutableProcess("P").startEvent().serviceTask(TASK_ID).endEvent().done();
        ExtensionElements extensions = model.newInstance(ExtensionElements.class);
        ServiceTask task = model.getModelElementById(TASK_ID);
        task.setExtensionElements(extensions);
        DomElement retry = extensions.getDomElement().getDocument().createElement(namespace, ELEMENT);
        retry.setTextContent(value);
        extensions.getDomElement().appendChild(retry);
        return model;
    }

    private static BpmnIntermediateModel modelWithRetry(String value) {
        ElementNode node = new ElementNode(TASK_ID, TASK_ID, "serviceTask");
        List<ElementNodeInput> inputs = new ArrayList<>();
        if (value != null) {
            ElementNodeInput retry = new ElementNodeInput();
            retry.setName("retryCycle");
            retry.setValue(value);
            inputs.add(retry);
        }
        node.setInputs(inputs);
        BpmnIntermediateModel model = new BpmnIntermediateModel();
        model.setNodes(new ArrayList<>(List.of(node)));
        return model;
    }

    private static List<DomElement> retryElements(BpmnModelInstance model) {
        DomElement extensions = model.getModelElementById(TASK_ID).getDomElement().getChildElements().stream()
                .filter(c -> "extensionElements".equals(c.getLocalName())).findFirst().orElse(null);
        return extensions == null ? List.of() : extensions.getChildElements().stream().filter(c -> ELEMENT.equals(c.getLocalName())).toList();
    }

    private static BpmnModelInstance merge(String sourceNamespace, String recordedValue, String editedValue, String renderedNamespace, String renderedValue) {
        BpmnIntermediateModel model = modelWithRetry(recordedValue);
        BpmnReverseRenderSnapshot snapshot = ReverseRenderSnapshotRecorder.record(withRetryElement(sourceNamespace, "R3/PT10M"), model);
        model.getNodes().get(0).setInputs(modelWithRetry(editedValue).getNodes().get(0).getInputs());

        BpmnModelInstance rendered = renderedValue == null
                ? Bpmn.createExecutableProcess("P").startEvent().serviceTask(TASK_ID).endEvent().done()
                : withRetryElement(renderedNamespace, renderedValue);
        new UnmodelledXmlMerger(snapshot, libraryWithoutAlias()).merge(rendered, model);
        assertDoesNotThrow(() -> Bpmn.convertToString(rendered));
        return rendered;
    }

    private void assertRemovalIsRespected(String sourceNamespace) {
        BpmnModelInstance rendered = merge(sourceNamespace, "R3/PT10M", null, null, null);

        assertEquals(0, retryElements(rendered).size(), "removing the retry cycle must not bring the source's back (" + sourceNamespace + ")");
    }

    private void assertChangeWritesASingleElement(String sourceNamespace) {
        BpmnModelInstance rendered = merge(sourceNamespace, "R3/PT10M", "R5/PT1M", FOX_NS, "R5/PT1M");

        List<DomElement> elements = retryElements(rendered);
        assertEquals(1, elements.size(), "a changed retry cycle must not leave the source's element beside the rendered one (" + sourceNamespace + ")");
        assertEquals("R5/PT1M", elements.get(0).getTextContent());
    }

    @Test
    void removalIsRespectedForAFoxSource() {
        assertRemovalIsRespected(FOX_NS);
    }

    @Test
    void removalIsRespectedForACamundaSource() {
        assertRemovalIsRespected(CAMUNDA_NS);
    }

    @Test
    void removalIsRespectedForAnActivitiSource() {
        assertRemovalIsRespected(ACTIVITI_NS);
    }

    @Test
    void aChangedValueWritesASingleElementForAFoxSource() {
        assertChangeWritesASingleElement(FOX_NS);
    }

    @Test
    void aChangedValueWritesASingleElementForACamundaSource() {
        assertChangeWritesASingleElement(CAMUNDA_NS);
    }

    @Test
    void aChangedValueWritesASingleElementForAnActivitiSource() {
        assertChangeWritesASingleElement(ACTIVITI_NS);
    }

    @Test
    void anUntouchedNodeWithACamundaSourceDoesNotGainADuplicate() {
        BpmnModelInstance rendered = merge(CAMUNDA_NS, "R3/PT10M", "R3/PT10M", FOX_NS, "R3/PT10M");

        assertEquals(1, retryElements(rendered).size(), "the rendered fox element and the camunda source element are the same setting");
    }
}
