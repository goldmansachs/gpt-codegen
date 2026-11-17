package org.rj.modelgen.bpmn.models.generation.validation;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.rj.modelgen.bpmn.component.BpmnComponentLibrary;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.llm.validation.beans.IntermediateModelValidationError;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConstantInputValidationTest {

    private static List<IntermediateModelValidationError> validateConstant(String value) {
        String json = """
                {"nodes":[
                  {"id":"processConfig","name":"Process Config","elementType":"processConfig","connectedTo":[]},
                  {"id":"start","name":"Start","elementType":"startEvent","connectedTo":[{"targetNode":"call"}]},
                  {"id":"call","name":"Call","elementType":"callActivity","connectedTo":[{"targetNode":"end"}],
                   "inputs":[{"name":"calledElement","value":%s,"variableSource":"CONSTANT"}]},
                  {"id":"end","name":"End","elementType":"endEvent","connectedTo":[]}
                ]}
                """.formatted(JSONObject.quote(value));
        BpmnIntermediateModel model = BpmnIntermediateModel.fromJson(new JSONObject(json));
        return new ValidateBpmnModel(BpmnComponentLibrary.defaultLibrary(), null).validate(model, Set.of());
    }

    private static boolean flagsRead(List<IntermediateModelValidationError> errors, String variable) {
        return errors.stream().anyMatch(e -> e.getError().contains("CONSTANT inputs cannot read variables") && e.getError().contains("[" + variable + "]"));
    }

    @Test
    void flagsAReadRightAfterLiteralText() {
        assertTrue(flagsRead(validateConstant("REQ.getVariable('requestId')"), "requestId"));
        assertTrue(flagsRead(validateConstant("REQ_getVariable('requestId')"), "requestId"));
        assertTrue(flagsRead(validateConstant("Request getVariable('requestId')"), "requestId"));
    }

    @Test
    void flagsAReadNestedInsideAnotherCallsArgumentRightAfterLiteralText() {
        assertTrue(flagsRead(validateConstant("getVariable('a', X.getVariable('b'))"), "a, b"));
    }

    @Test
    void flagsAGlobalReadRightAfterLiteralText() {
        assertTrue(validateConstant("USER.getGlobalVariable('currentUserId', [])").stream()
                .anyMatch(e -> e.getError().contains("CONSTANT inputs cannot read global variables")));
    }

    @Test
    void allowsPlainText() {
        assertFalse(validateConstant("some.process").stream().anyMatch(e -> e.getError().contains("CONSTANT inputs cannot")));
    }
}
