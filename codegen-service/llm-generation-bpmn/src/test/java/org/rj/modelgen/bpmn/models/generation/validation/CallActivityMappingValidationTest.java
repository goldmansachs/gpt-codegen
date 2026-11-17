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

// A target-only mapping is schema-valid but renders an empty camunda:in/out that maps nothing.
class CallActivityMappingValidationTest {

    private static List<IntermediateModelValidationError> validate(String mappingJson) {
        String json = """
                {"nodes":[
                  {"id":"processConfig","name":"Process Config","elementType":"processConfig","connectedTo":[]},
                  {"id":"start","name":"Start","elementType":"startEvent","connectedTo":[{"targetNode":"call"}]},
                  {"id":"call","name":"Call","elementType":"callActivity","connectedTo":[{"targetNode":"end"}],
                   "inputs":[{"name":"calledElement","value":"some.process","variableSource":"CONSTANT"}, %s]},
                  {"id":"end","name":"End","elementType":"endEvent","connectedTo":[]}
                ]}
                """.formatted(mappingJson);
        BpmnIntermediateModel model = BpmnIntermediateModel.fromJson(new JSONObject(json));
        return new ValidateBpmnModel(new BpmnComponentLibrary(), null).validate(model, Set.of());
    }

    private static final String MAPPING_WITH_ONLY_TARGET = """
            {"name":"inputMapping","properties":[{"name":"target","value":"requestId","variableSource":"CONSTANT"}]}""";

    private static final String MAPPING_WITH_SOURCE = """
            {"name":"inputMapping","properties":[
              {"name":"source","value":"requestId","variableSource":"CONSTANT"},
              {"name":"target","value":"requestId","variableSource":"CONSTANT"}]}""";

    @Test
    void flagsAMappingWithOnlyATarget() {
        List<IntermediateModelValidationError> errors = validate(MAPPING_WITH_ONLY_TARGET);

        assertTrue(errors.stream().anyMatch(e -> e.getError().contains("maps nothing")),
                "a target-only mapping maps nothing and must be flagged");
    }

    @Test
    void allowsAMappingWithASource() {
        List<IntermediateModelValidationError> errors = validate(MAPPING_WITH_SOURCE);

        assertFalse(errors.stream().anyMatch(e -> e.getError().contains("maps nothing")));
    }
}
