package org.rj.modelgen.bpmn.models.generation.multilevel.states;

import org.junit.jupiter.api.Test;
import org.rj.modelgen.bpmn.component.BpmnComponent;
import org.rj.modelgen.bpmn.component.BpmnComponentLibrary;
import org.rj.modelgen.bpmn.component.common.BpmnComponentVariableType;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.bpmn.intrep.model.ElementNode;
import org.rj.modelgen.bpmn.intrep.model.ElementNodeInput;
import org.rj.modelgen.llm.component.ComponentInputResolutionStrategy;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

// The same nested input name under different parents can carry different resolution strategies.
class UnresolvedInputIdentificationTest {

    private static BpmnComponent.InputVariable input(String name, ComponentInputResolutionStrategy strategy) {
        return new BpmnComponent.InputVariable(name, name, BpmnComponentVariableType.String, false, null, null, List.of(), List.of(), List.of(), strategy);
    }

    private static BpmnComponent.InputVariable group(String name, BpmnComponentVariableType type, BpmnComponent.InputVariable... properties) {
        return new BpmnComponent.InputVariable(name, name, type, false, null, null, List.of(properties), List.of(), List.of(), null);
    }

    private static BpmnComponentLibrary library() {
        BpmnComponent component = new BpmnComponent();
        component.setName("userTask");
        component.setRequiredInputs(List.of(
                group("pageActions", BpmnComponentVariableType.Array,
                        input("discoveryPath", ComponentInputResolutionStrategy.INFERRED), input("formId", ComponentInputResolutionStrategy.INFERRED)),
                group("webViewPanel", BpmnComponentVariableType.Object, input("discoveryPath", ComponentInputResolutionStrategy.USER_REQUIRED)),
                group("formPanel", BpmnComponentVariableType.Object, input("formId", ComponentInputResolutionStrategy.INFERRED_CONFIRM))));
        return new BpmnComponentLibrary(List.of(component));
    }

    private static ElementNodeInput missing(String name, String value) {
        ElementNodeInput input = new ElementNodeInput();
        input.setName(name);
        input.setValue(value);
        input.setIsProvided(false);
        return input;
    }

    private static ElementNodeInput parent(String name, ElementNodeInput... properties) {
        ElementNodeInput parent = new ElementNodeInput();
        parent.setName(name);
        parent.setProperties(List.of(properties));
        return parent;
    }

    private static BpmnIntermediateModel modelWith(ElementNodeInput... inputs) {
        ElementNode node = new ElementNode("Task_1", "Task", "userTask");
        node.setInputs(new ArrayList<>(List.of(inputs)));
        BpmnIntermediateModel model = new BpmnIntermediateModel();
        model.setNodes(new ArrayList<>(List.of(node)));
        return model;
    }

    @Test
    void aUserRequiredInputIsNotShadowedByAnEarlierSiblingWithTheSameName() {
        var unresolved = PrepareBpmnModelForRendering.identifyUnresolvedInputs(
                modelWith(parent("webViewPanel", missing("discoveryPath", "/x"))), library());

        assertEquals(1, unresolved.size(), "webViewPanel.discoveryPath is USER_REQUIRED even though pageActions.discoveryPath is not");
        assertEquals("webViewPanel.discoveryPath", unresolved.get(0).getInputKey());
    }

    @Test
    void aNestedInputUsesItsOwnParentsResolutionStrategy() {
        var unresolved = PrepareBpmnModelForRendering.identifyUnresolvedInputs(
                modelWith(parent("formPanel", missing("formId", "f1"))), library());

        assertEquals(1, unresolved.size(), "formPanel.formId needs confirmation even though pageActions.formId does not");
        assertEquals("formPanel.formId", unresolved.get(0).getInputKey());
    }

    @Test
    void anInferredNestedInputIsStillNotReportedAsUnresolved() {
        var unresolved = PrepareBpmnModelForRendering.identifyUnresolvedInputs(
                modelWith(parent("pageActions", missing("discoveryPath", "/x"))), library());

        assertTrue(unresolved.isEmpty());
    }
}
