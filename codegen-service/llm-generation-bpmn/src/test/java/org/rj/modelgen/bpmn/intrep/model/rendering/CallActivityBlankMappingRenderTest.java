package org.rj.modelgen.bpmn.intrep.model.rendering;

import org.camunda.bpm.model.bpmn.Bpmn;
import org.camunda.bpm.model.bpmn.BpmnModelInstance;
import org.camunda.bpm.model.bpmn.instance.CallActivity;
import org.camunda.bpm.model.xml.instance.DomElement;
import org.junit.jupiter.api.Test;
import org.rj.modelgen.bpmn.component.BpmnComponentLibrary;
import org.rj.modelgen.bpmn.intrep.model.ElementNodeInput;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class CallActivityBlankMappingRenderTest {

    private static final String ACTIVITI_NS = "http://activiti.org/bpmn";

    @Test
    void doesNotWriteBlankMappingAttributes() {
        CallActivityTaskNode node = new CallActivityTaskNode("call", "Call");
        ElementNodeInput mapping = new ElementNodeInput();
        mapping.setName("inputMapping");
        mapping.setProperties(new ArrayList<>(List.of(
                ElementNodeInput.createConstant("source", ""),
                ElementNodeInput.createConstant("sourceExpression", "  "),
                ElementNodeInput.createConstant("target", "requestId"))));
        node.setInputs(new ArrayList<>(List.of(ElementNodeInput.createConstant("calledElement", "some.process"), mapping)));

        BpmnModelInstance rendered = node.render(Bpmn.createExecutableProcess("P").startEvent(),
                BpmnComponentLibrary.defaultLibrary().getComponentByName("callActivity").orElseThrow(), ACTIVITI_NS);

        CallActivity task = rendered.getModelElementById("call");
        List<DomElement> in = task.getExtensionElements().getDomElement().getChildElementsByNameNs(ACTIVITI_NS, "in");
        assertEquals(1, in.size());
        assertFalse(in.get(0).hasAttribute("source"));
        assertFalse(in.get(0).hasAttribute("sourceExpression"));
        assertEquals("requestId", in.get(0).getAttribute("target"));
    }
}
