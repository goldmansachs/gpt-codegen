package org.rj.modelgen.bpmn.models.generation.validation;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.rj.modelgen.bpmn.component.BpmnComponentLibrary;
import org.rj.modelgen.bpmn.component.globalvars.library.BpmnGlobalVariableLibrary;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.llm.validation.beans.IntermediateModelValidationError;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

// A two-arg getVariable('x', 'NodeId') is only valid if NodeId sets 'x'.
class WritesRootInPlaceValidationTest {

    private static List<IntermediateModelValidationError> validate(String producerScript) {
        String json = """
                {"nodes":[
                  {"id":"processConfig","name":"Process Config","elementType":"processConfig","connectedTo":[]},
                  {"id":"start","name":"Start","elementType":"startEvent","connectedTo":[{"targetNode":"producer"}]},
                  {"id":"producer","name":"Producer","elementType":"scriptTask","connectedTo":[{"targetNode":"consumer"}],
                   "inputs":[{"name":"script","value":%s,"variableSource":"SCRIPT"}]},
                  {"id":"consumer","name":"Consumer","elementType":"scriptTask","connectedTo":[{"targetNode":"end"}],
                   "inputs":[{"name":"script","value":%s,"variableSource":"SCRIPT"}]},
                  {"id":"end","name":"End","elementType":"endEvent","connectedTo":[]}
                ]}
                """.formatted(JSONObject.quote(producerScript), JSONObject.quote("def x = getVariable('m', 'producer')"));
        BpmnIntermediateModel model = BpmnIntermediateModel.fromJson(new JSONObject(json));
        return new ValidateBpmnModel(BpmnComponentLibrary.fullLibrary(), new BpmnGlobalVariableLibrary(List.of())).validate(model, Set.of());
    }

    @Test
    void anInPlaceMutationCountsAsSettingTheVariable() {
        List<IntermediateModelValidationError> errors = validate("getVariable('m').put('k', 'v')");

        assertFalse(errors.stream().anyMatch(e -> e.getError().contains("does not set it")),
                "an in-place mutation of the named variable must satisfy the two-arg source-node check");
    }

    @Test
    void aPlainReadDoesNotCountAsSettingTheVariable() {
        List<IntermediateModelValidationError> errors = validate("log(getVariable('m'))");

        assertTrue(errors.stream().anyMatch(e -> e.getError().contains("does not set it")),
                "a plain read of the named variable must not satisfy the two-arg source-node check");
    }
}
