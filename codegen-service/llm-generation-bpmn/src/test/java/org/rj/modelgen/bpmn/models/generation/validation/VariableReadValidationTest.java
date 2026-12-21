package org.rj.modelgen.bpmn.models.generation.validation;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.rj.modelgen.bpmn.component.BpmnComponentLibrary;
import org.rj.modelgen.bpmn.component.globalvars.library.BpmnGlobalVariableLibrary;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.llm.validation.beans.IntermediateModelValidationError;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VariableReadValidationTest {

    private static List<IntermediateModelValidationError> validate(String json, boolean isSubModel, PayloadVariable... start) {
        final var validator = new ValidateBpmnModel(BpmnComponentLibrary.fullLibrary(), new BpmnGlobalVariableLibrary(List.of()));
        final var model = BpmnIntermediateModel.fromJson(new JSONObject(json));
        return validator.validate(model, Set.of(start), isSubModel);
    }

    private static List<IntermediateModelValidationError> validateScript(String script, boolean isSubModel, PayloadVariable... start) {
        String json = """
                {"nodes":[
                  {"id":"processConfig","name":"Process Config","elementType":"processConfig","connectedTo":[]},
                  {"id":"start","name":"Start","elementType":"startEvent","connectedTo":[{"targetNode":"task"}]},
                  {"id":"task","name":"Task","elementType":"scriptTask","connectedTo":[{"targetNode":"end"}],
                   "inputs":[{"name":"script","value":%s,"variableSource":"SCRIPT"}]},
                  {"id":"end","name":"End","elementType":"endEvent","connectedTo":[]}
                ]}
                """.formatted(JSONObject.quote(script));
        return validate(json, isSubModel, start);
    }

    private static void assertNoErrors(List<IntermediateModelValidationError> errors) {
        assertTrue(errors.isEmpty(), errors.toString());
    }

    private static boolean hasError(List<IntermediateModelValidationError> errors, String text) {
        return errors.stream().anyMatch(e -> e.getError().contains(text));
    }

    @Test
    void dateMethodsOfTheGroovyUsedAtRuntimeAreKnown() {
        assertNoErrors(validateScript("setVariable('at', new Date().format(\"yyyy-MM-dd'T'HH:mm:ss\"), 'String')", false));
    }

    @Test
    void anUndefinedMethodIsStillAnError() {
        assertTrue(hasError(validateScript("def x = notAFunction(1)", false), "notAFunction"));
    }

    @Test
    void anUndefinedVariableIsStillAnError() {
        assertTrue(hasError(validateScript("def x = undefinedName + 1", false), "undefinedName"));
    }

    @Test
    void aScriptOfASubprocessIsNotRunOnDummyDataButTheModelAsAWholeRunsIt() {
        final String script = "def c = getVariable('company'); log.info(c.ticker)";

        assertNoErrors(validateScript(script, true));
        assertTrue(hasError(validateScript(script, false, new PayloadVariable("company", "object")), "No such property: log"));
    }

    @Test
    void theElementOfAnIteratedNodeIsAVariableOfThatNode() {
        String json = """
                {"nodes":[
                  {"id":"processConfig","name":"Process Config","elementType":"processConfig","connectedTo":[]},
                  {"id":"start","name":"Start","elementType":"startEvent","connectedTo":[{"targetNode":"loop"}]},
                  {"id":"loop","name":"Loop","elementType":"scriptTask","connectedTo":[{"targetNode":"after"}],
                   "iterationConfig":{"list":"getVariable('items')","itemInList":"item","sequential":true},
                   "inputs":[{"name":"script","value":"def x = getVariable('item'); setVariable('y', x, 'Object')","variableSource":"SCRIPT"}]},
                  {"id":"after","name":"After","elementType":"scriptTask","connectedTo":[{"targetNode":"end"}],
                   "inputs":[{"name":"script","value":"def x = getVariable('item')","variableSource":"SCRIPT"}]},
                  {"id":"end","name":"End","elementType":"endEvent","connectedTo":[]}
                ]}
                """;
        List<IntermediateModelValidationError> errors = validate(json, false, new PayloadVariable("items", "array"));

        assertEquals(1, errors.size(), errors.toString());
        assertEquals("after", errors.get(0).getLocation());
    }

    private static final String MAIN_WITH_SUBPROCESS = """
            {"nodes":[
              {"id":"processConfig","name":"Process Config","elementType":"processConfig","connectedTo":[]},
              {"id":"start","name":"Start","elementType":"startEvent","connectedTo":[{"targetNode":"callSP1"}]},
              {"id":"callSP1","name":"Call SP1","elementType":"subprocessCallNode","connectedTo":[{"targetNode":"reader"}],
               "inputs":[{"name":"subProcessId","value":"SP1","variableSource":"CONSTANT"},
                         {"name":"exitScript","value":"def a = getVariable('fromSub')","variableSource":"SCRIPT"}]},
              {"id":"reader","name":"Reader","elementType":"scriptTask","connectedTo":[{"targetNode":"end"}],
               "inputs":[{"name":"script","value":"def x = getVariable('fromSub', 'callSP1'); def y = getVariable('fromSub')","variableSource":"SCRIPT"}]},
              {"id":"end","name":"End","elementType":"endEvent","connectedTo":[]}
            ],
            "subModels":[{"subProcessConfig":{"subProcessId":"SP1"},"nodes":[
              {"id":"s","name":"S","elementType":"startEvent","connectedTo":[{"targetNode":"w"}]},
              {"id":"w","name":"W","elementType":"scriptTask","connectedTo":[{"targetNode":"e"}],
               "inputs":[{"name":"script","value":"setVariable('fromSub', 1, 'Integer')","variableSource":"SCRIPT"}]},
              {"id":"e","name":"E","elementType":"endEvent","connectedTo":[]}]}]}
            """;

    @Test
    void whatAnInlineSubprocessWritesIsAvailableAfterItsCallNodeInTheCombinedModel() {
        assertNoErrors(validate(MAIN_WITH_SUBPROCESS, false));
    }

    @Test
    void aSubprocessIdUsedAsTheSourceNodeIsExplained() {
        String json = MAIN_WITH_SUBPROCESS.replace("getVariable('fromSub', 'callSP1')", "getVariable('fromSub', 'SP1')");

        List<IntermediateModelValidationError> errors = validate(json, false);

        assertTrue(hasError(errors, "'SP1' is a subprocess id, not a node"), errors.toString());
        assertTrue(hasError(errors, "'callSP1'"), errors.toString());
    }

    @Test
    void aNodeWithoutANameIsReportedAgainstThatNodeSoTheRetryStaysScoped() {
        String json = """
                {"nodes":[
                  {"id":"processConfig","name":"Process Config","elementType":"processConfig","connectedTo":[]},
                  {"id":"start","name":"Start","elementType":"startEvent","connectedTo":[{"targetNode":"merge"}]},
                  {"id":"merge","name":"","elementType":"exclusiveGateway","connectedTo":[{"targetNode":"end"}]},
                  {"id":"end","name":"End","elementType":"endEvent","connectedTo":[]}
                ]}
                """;

        List<IntermediateModelValidationError> errors = validate(json, false);

        assertTrue(errors.stream().anyMatch(e -> "merge".equals(e.getLocation()) && e.getError().contains("has no name")), errors.toString());
    }

    @Test
    void whatRunsAfterABoundaryEventHasSeenWhatTheActivityItIsAttachedToHasSeen() {
        String json = """
                {"nodes":[
                  {"id":"processConfig","name":"Process Config","elementType":"processConfig","connectedTo":[]},
                  {"id":"start","name":"Start","elementType":"startEvent","connectedTo":[{"targetNode":"writer"}]},
                  {"id":"writer","name":"Writer","elementType":"scriptTask","connectedTo":[{"targetNode":"task"}],
                   "inputs":[{"name":"script","value":"setVariable('v', 1, 'Integer')","variableSource":"SCRIPT"}]},
                  {"id":"task","name":"Task","elementType":"scriptTask","connectedTo":[{"targetNode":"end"}],
                   "inputs":[{"name":"script","value":"def a = 1","variableSource":"SCRIPT"}],
                   "events":[{"id":"timer","name":"Timer","eventType":"timerBoundaryEvent","cancelActivity":false,
                     "inputs":[{"name":"timeDuration","value":"PT2H","variableSource":"CONSTANT"}],"connectedTo":[{"targetNode":"escalate"}]}]},
                  {"id":"escalate","name":"Escalate","elementType":"scriptTask","connectedTo":[{"targetNode":"escalated"}],
                   "inputs":[{"name":"script","value":"def x = getVariable('v')","variableSource":"SCRIPT"}]},
                  {"id":"end","name":"End","elementType":"endEvent","connectedTo":[]},
                  {"id":"escalated","name":"Escalated","elementType":"endEvent","connectedTo":[]}
                ]}
                """;

        assertNoErrors(validate(json, false));
    }

    @Test
    void theCaughtErrorOfAnErrorBoundaryEventIsReadableInEveryNodeAfterIt() {
        String json = """
                {"nodes":[
                  {"id":"processConfig","name":"Process Config","elementType":"processConfig","connectedTo":[]},
                  {"id":"start","name":"Start","elementType":"startEvent","connectedTo":[{"targetNode":"task"}]},
                  {"id":"task","name":"Task","elementType":"scriptTask","connectedTo":[{"targetNode":"end"}],
                   "inputs":[{"name":"script","value":"def a = 1","variableSource":"SCRIPT"}],
                   "events":[{"id":"guard","name":"Guard","eventType":"errorBoundaryEvent","inputs":[{"name":"errorRef","value":"com.gs.abc","variableSource":"CONSTANT"}],
                     "connectedTo":[{"targetNode":"first"}]}]},
                  {"id":"first","name":"First","elementType":"scriptTask","connectedTo":[{"targetNode":"second"}],
                   "inputs":[{"name":"script","value":"def a = 1","variableSource":"SCRIPT"}]},
                  {"id":"second","name":"Second","elementType":"scriptTask","connectedTo":[{"targetNode":"failed"}],
                   "inputs":[{"name":"script","value":"def c = getVariable('errorCode'); def m = getVariable('errorMessage')","variableSource":"SCRIPT"}]},
                  {"id":"end","name":"End","elementType":"endEvent","connectedTo":[]},
                  {"id":"failed","name":"Failed","elementType":"endEvent","connectedTo":[]}
                ]}
                """;

        assertNoErrors(validate(json, false));
        assertTrue(hasError(validate(json.replace("getVariable('errorCode')", "getVariable('reasonCode')"), false), "reasonCode"), "an output that is not persistent stays limited to the next node");
    }

}
