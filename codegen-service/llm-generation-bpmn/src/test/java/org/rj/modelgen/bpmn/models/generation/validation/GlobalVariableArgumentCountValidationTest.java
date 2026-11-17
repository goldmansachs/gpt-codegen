package org.rj.modelgen.bpmn.models.generation.validation;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.rj.modelgen.bpmn.component.BpmnComponentLibrary;
import org.rj.modelgen.bpmn.component.globalvars.library.BpmnGlobalVariable;
import org.rj.modelgen.bpmn.component.globalvars.library.BpmnGlobalVariable.GlobalVariableArgument;
import org.rj.modelgen.bpmn.component.globalvars.library.BpmnGlobalVariableLibrary;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.llm.validation.beans.IntermediateModelValidationError;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GlobalVariableArgumentCountValidationTest {

    private static List<IntermediateModelValidationError> validateExpression(String value) {
        BpmnGlobalVariable lookup = new BpmnGlobalVariable();
        lookup.setName("lookup");
        lookup.setResolveValue("runtime.lookup($1)");
        GlobalVariableArgument key = new GlobalVariableArgument();
        key.setName("key");
        lookup.setArguments(List.of(key));

        String json = """
                {"nodes":[
                  {"id":"processConfig","name":"Process Config","elementType":"processConfig","connectedTo":[]},
                  {"id":"start","name":"Start","elementType":"startEvent","connectedTo":[{"targetNode":"call"}]},
                  {"id":"call","name":"Call","elementType":"callActivity","connectedTo":[{"targetNode":"end"}],
                   "inputs":[{"name":"calledElement","value":"some.process","variableSource":"CONSTANT"},{"name":"businessKey","value":%s,"variableSource":"EXPRESSION"}]},
                  {"id":"end","name":"End","elementType":"endEvent","connectedTo":[]}
                ]}
                """.formatted(JSONObject.quote(value));
        BpmnIntermediateModel model = BpmnIntermediateModel.fromJson(new JSONObject(json));
        return new ValidateBpmnModel(BpmnComponentLibrary.defaultLibrary(), new BpmnGlobalVariableLibrary(List.of(lookup))).validate(model, Set.of());
    }

    private static boolean flagsArgumentCount(List<IntermediateModelValidationError> errors) {
        return errors.stream().anyMatch(e -> e.getError().contains("number of provided arguments"));
    }

    @Test
    void flagsACallWithNoArgumentsToAGlobalThatNeedsOne() {
        assertTrue(flagsArgumentCount(validateExpression("getGlobalVariable('lookup', [])")));
    }

    @Test
    void allowsACallWithTheRequiredArgument() {
        assertFalse(flagsArgumentCount(validateExpression("getGlobalVariable('lookup', ['id'])")));
    }
}
