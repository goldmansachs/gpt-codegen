package org.rj.modelgen.bpmn.generation.render;

import org.camunda.bpm.model.bpmn.Bpmn;
import org.camunda.bpm.model.bpmn.BpmnModelInstance;
import org.camunda.bpm.model.bpmn.instance.Process;
import org.camunda.bpm.model.xml.instance.DomElement;
import org.junit.jupiter.api.Test;
import org.rj.modelgen.bpmn.component.BpmnComponent;
import org.rj.modelgen.bpmn.component.BpmnComponentLibrary;
import org.rj.modelgen.bpmn.component.common.BpmnComponentVariableType;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.llm.intrep.IntermediateModelParser;

import java.util.Collection;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class WorkflowActionRenderingTest {

    private static BpmnComponent.InputVariable property(String name, String alias) {
        return new BpmnComponent.InputVariable(name, name, BpmnComponentVariableType.String, false, null, alias, List.of(), List.of(), List.of(), null);
    }

    private static BpmnComponentLibrary libraryDeclaringTheActionInput() {
        BpmnComponent processConfig = new BpmnComponent();
        processConfig.setName("processConfig");
        processConfig.setRequiredInputs(List.of(new BpmnComponent.InputVariable("action", "action", BpmnComponentVariableType.Array, false, null, "workflowActionDetails",
                List.of(property("actionId", "name"), property("actionType", "action")), List.of(), List.of(), null)));
        return new BpmnComponentLibrary(List.of(processConfig)).merge(BpmnComponentLibrary.defaultLibrary());
    }

    private static BpmnIntermediateModel modelWithAction() {
        return new IntermediateModelParser<>(BpmnIntermediateModel.class).parse("""
                {"nodes":[
                  {"id":"proc","name":"Process","elementType":"processConfig","connectedTo":[],
                   "inputs":[{"name":"action","properties":[
                     {"name":"actionId","value":"SEND_MESSAGE_x"},
                     {"name":"actionType","value":"SEND_MESSAGE"},
                     {"name":"stableId","value":"abc1234"},
                     {"name":"actionFormDetailsFormId","value":"form-1"}]}]},
                  {"id":"start","name":"Start","elementType":"startEvent","connectedTo":[{"targetNode":"end"}]},
                  {"id":"end","name":"End","elementType":"endEvent","connectedTo":[]}
                ]}
                """).orElseThrow(err -> new IllegalStateException(err.toString()));
    }

    private static DomElement renderedAction(BpmnModelInstance model) {
        Process process = model.getModelElementsByType(Process.class).iterator().next();
        return process.getExtensionElements().getDomElement().getChildElements().stream()
                .filter(c -> "workflowActionDetails".equals(c.getLocalName())).findFirst().orElseThrow();
    }

    @Test
    void declaredPropertiesRenderUnderTheirAliasAndUndeclaredOnesAreNotLeakedAsAttributes() {
        BpmnModelInstance rendered = new BasicBpmnModelGenerator().generateModel(modelWithAction(), libraryDeclaringTheActionInput()).getValue();

        assertDoesNotThrow(() -> Bpmn.convertToString(rendered));
        DomElement action = renderedAction(rendered);
        assertEquals("SEND_MESSAGE_x", action.getAttribute("name"));
        assertEquals("SEND_MESSAGE", action.getAttribute("action"));
        assertNull(action.getAttribute("actionFormDetailsFormId"), "a property the schema does not declare must not become an XML attribute");
        assertNull(action.getAttribute("actionId"), "declared properties render under their alias only");
        assertNull(action.getAttribute("stableId"), "an identity attribute is only written when the generator declares it");
    }

    @Test
    void anIdentityAttributeTheGeneratorDeclaresIsRenderedEvenThoughTheSchemaDoesNotDeclareIt() {
        BasicBpmnModelGenerator generator = new BasicBpmnModelGenerator() {
            @Override
            protected Collection<String> extraIdentityAttributes() {
                return List.of("stableId");
            }
        };

        DomElement action = renderedAction(generator.generateModel(modelWithAction(), libraryDeclaringTheActionInput()).getValue());

        assertEquals("abc1234", action.getAttribute("stableId"));
        assertNull(action.getAttribute("actionFormDetailsFormId"));
    }
}
