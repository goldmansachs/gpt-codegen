package org.rj.modelgen.bpmn.models.generation.validation;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.rj.modelgen.bpmn.component.BpmnComponent;
import org.rj.modelgen.bpmn.component.BpmnComponentLibrary;
import org.rj.modelgen.bpmn.component.globalvars.library.BpmnGlobalVariableLibrary;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.llm.validation.beans.IntermediateModelValidationError;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CombinedModelValidationTest {

    private static String model(String mainWriter, String callExtras, String subScript) {
        return """
                {"nodes":[
                  {"id":"processConfig","name":"Process Config","elementType":"processConfig","connectedTo":[]},
                  {"id":"start","name":"Start","elementType":"startEvent","connectedTo":[{"targetNode":"writer"}]},
                  {"id":"writer","name":"Writer","elementType":"scriptTask","connectedTo":[{"targetNode":"callSP1"}],
                   "inputs":[{"name":"script","value":%s,"variableSource":"SCRIPT"}]},
                  {"id":"callSP1","name":"Call SP1","elementType":"subprocessCallNode","connectedTo":[{"targetNode":"end"}] %s,
                   "inputs":[{"name":"subProcessId","value":"SP1","variableSource":"CONSTANT"}]},
                  {"id":"end","name":"End","elementType":"endEvent","connectedTo":[]}
                ],
                "subModels":[{"subProcessConfig":{"subProcessId":"SP1"},"nodes":[
                  {"id":"s","name":"S","elementType":"startEvent","connectedTo":[{"targetNode":"w"}]},
                  {"id":"w","name":"W","elementType":"scriptTask","connectedTo":[{"targetNode":"e"}],
                   "inputs":[{"name":"script","value":%s,"variableSource":"SCRIPT"}]},
                  {"id":"e","name":"E","elementType":"endEvent","connectedTo":[]}]}]}
                """.formatted(JSONObject.quote(mainWriter), callExtras, JSONObject.quote(subScript));
    }

    private static ValidateBpmnModel validator() {
        return new ValidateBpmnModel(BpmnComponentLibrary.fullLibrary(), new BpmnGlobalVariableLibrary(List.of()));
    }

    private static List<IntermediateModelValidationError> combined(String json) {
        return combined(json, Set.of());
    }

    private static List<IntermediateModelValidationError> combined(String json, Set<PayloadVariable> startingPayload) {
        return validator().validate(BpmnIntermediateModel.fromJson(new JSONObject(json)), startingPayload, false);
    }

    @Test
    void aSubprocessMayReadWhatTheCallerWroteBeforeCallingIt() {
        List<IntermediateModelValidationError> errors = combined(model("setVariable('company', [name: 'x'], 'Object')", "", "def c = getVariable('company'); setVariable('n', c.name, 'String')"));

        assertTrue(errors.isEmpty(), errors.toString());
    }

    @Test
    void aSubprocessReadingSomethingNobodyProvidedIsReportedAtThatNode() {
        List<IntermediateModelValidationError> errors = combined(model("setVariable('other', 1, 'Integer')", "", "def c = getVariable('company')"));

        assertEquals(1, errors.size(), errors.toString());
        assertEquals("w", errors.get(0).getLocation());
        assertTrue(errors.get(0).getError().contains("'company' which is not available"), errors.toString());
    }

    @Test
    void theLoopItemOfTheCallNodeIsProvidedToTheSubprocess() {
        String iteration = ",\"iterationConfig\":{\"list\":\"getVariable('items')\",\"itemInList\":\"company\",\"sequential\":true}";

        List<IntermediateModelValidationError> errors = combined(model("setVariable('items', [], 'Array')", iteration, "def c = getVariable('company'); setVariable('n', c.name, 'String')"));

        assertTrue(errors.isEmpty(), errors.toString());
    }

    @Test
    void whatTheSubprocessWritesIsStillAvailableToTheCallerAfterwards() {
        String json = """
                {"nodes":[
                  {"id":"processConfig","name":"Process Config","elementType":"processConfig","connectedTo":[]},
                  {"id":"start","name":"Start","elementType":"startEvent","connectedTo":[{"targetNode":"callSP1"}]},
                  {"id":"callSP1","name":"Call SP1","elementType":"subprocessCallNode","connectedTo":[{"targetNode":"after"}],
                   "inputs":[{"name":"subProcessId","value":"SP1","variableSource":"CONSTANT"}]},
                  {"id":"after","name":"After","elementType":"scriptTask","connectedTo":[{"targetNode":"end"}],
                   "inputs":[{"name":"script","value":"def x = getVariable('fromSub')","variableSource":"SCRIPT"}]},
                  {"id":"end","name":"End","elementType":"endEvent","connectedTo":[]}
                ],
                "subModels":[{"subProcessConfig":{"subProcessId":"SP1"},"nodes":[
                  {"id":"s","name":"S","elementType":"startEvent","connectedTo":[{"targetNode":"w"}]},
                  {"id":"w","name":"W","elementType":"scriptTask","connectedTo":[{"targetNode":"e"}],
                   "inputs":[{"name":"script","value":"setVariable('fromSub', 1, 'Integer')","variableSource":"SCRIPT"}]},
                  {"id":"e","name":"E","elementType":"endEvent","connectedTo":[]}]}]}
                """;

        final var errors = combined(json);
        assertTrue(errors.isEmpty(), errors.toString());
    }

    @Test
    void aSubprocessMayReadTheStartingPayloadOfTheProcess() {
        final String json = model("setVariable('other', 1, 'Integer')", "", "def n = getVariable('employee.name')");

        List<IntermediateModelValidationError> errors = combined(json, Set.of(new PayloadVariable("employee.name", "string")));

        assertTrue(errors.isEmpty(), errors.toString());
    }

    // The tests above expect no findings, which a walk that stopped early would also give: each twin below fails the same model shape on purpose.

    @Test
    void theLoopItemTwinIsReportedWhenTheItemHasAnotherName() {
        String iteration = ",\"iterationConfig\":{\"list\":\"getVariable('items')\",\"itemInList\":\"other\",\"sequential\":true}";

        assertEquals(1, combined(model("setVariable('items', [], 'Array')", iteration, "def c = getVariable('company')")).size());
    }

    @Test
    void theStartingPayloadTwinIsReportedWithoutTheStartingPayload() {
        final String json = model("setVariable('other', 1, 'Integer')", "", "def n = getVariable('employee.name')");

        assertEquals(1, combined(json).size());
    }

    @Test
    void aSubprocessCalledFromTwoCallNodesReportsAProblemOnce() {
        String json = """
                {"nodes":[
                  {"id":"processConfig","name":"Process Config","elementType":"processConfig","connectedTo":[]},
                  {"id":"start","name":"Start","elementType":"startEvent","connectedTo":[{"targetNode":"call1"}]},
                  {"id":"call1","name":"Call 1","elementType":"subprocessCallNode","connectedTo":[{"targetNode":"call2"}],
                   "inputs":[{"name":"subProcessId","value":"SP1","variableSource":"CONSTANT"}]},
                  {"id":"call2","name":"Call 2","elementType":"subprocessCallNode","connectedTo":[{"targetNode":"end"}],
                   "inputs":[{"name":"subProcessId","value":"SP1","variableSource":"CONSTANT"}]},
                  {"id":"end","name":"End","elementType":"endEvent","connectedTo":[]}
                ],
                "subModels":[{"subProcessConfig":{"subProcessId":"SP1"},"nodes":[
                  {"id":"s","name":"S","elementType":"startEvent","connectedTo":[{"targetNode":"w"}]},
                  {"id":"w","name":"W","elementType":"scriptTask","connectedTo":[{"targetNode":"e"}],
                   "inputs":[{"name":"script","value":"def c = getVariable('company')","variableSource":"SCRIPT"}]},
                  {"id":"e","name":"E","elementType":"endEvent","connectedTo":[]}]}]}
                """;

        final var errors = combined(json);
        assertEquals(1, errors.size(), errors.toString());
    }

    @Test
    void aCallNodeWithoutAnyMergedSubprocessIsNotAFailure() {
        String json = """
                {"nodes":[
                  {"id":"processConfig","name":"Process Config","elementType":"processConfig","connectedTo":[]},
                  {"id":"start","name":"Start","elementType":"startEvent","connectedTo":[{"targetNode":"call1"}]},
                  {"id":"call1","name":"Call 1","elementType":"subprocessCallNode","connectedTo":[{"targetNode":"end"}],
                   "inputs":[{"name":"subProcessId","value":"SP1","variableSource":"CONSTANT"}]},
                  {"id":"end","name":"End","elementType":"endEvent","connectedTo":[]}
                ]}
                """;

        final var errors = combined(json);
        assertTrue(errors.isEmpty(), errors.toString());
    }

    @Test
    void aMissingVariableSourceIsReportedAndStopsTheDataFlowWalk() {
        String json = """
                {"nodes":[
                  {"id":"processConfig","name":"Process Config","elementType":"processConfig","connectedTo":[],
                   "inputs":[{"name":"action","properties":[{"name":"actionId","value":"terminate"}]}]},
                  {"id":"start","name":"Start","elementType":"startEvent","connectedTo":[{"targetNode":"end"}]},
                  {"id":"end","name":"End","elementType":"endEvent","connectedTo":[]}
                ]}
                """;

        List<IntermediateModelValidationError> errors = combined(json);

        assertEquals(1, errors.size(), errors.toString());
        assertTrue(errors.get(0).getError().contains("variableSource"), errors.toString());
    }

    @Test
    void theStructureOfTheMainProcessAndOfASubprocessIsCheckedToo() {
        String json = """
                {"nodes":[
                  {"id":"processConfig","name":"Process Config","elementType":"processConfig","connectedTo":[]},
                  {"id":"start","name":"Start","elementType":"startEvent","connectedTo":[{"targetNode":"call1"}]},
                  {"id":"call1","name":"Call 1","elementType":"subprocessCallNode","connectedTo":[{"targetNode":"end"}],
                   "inputs":[{"name":"subProcessId","value":"SP1","variableSource":"CONSTANT"}]},
                  {"id":"end","name":"End","elementType":"endEvent","connectedTo":[]}
                ],
                "subModels":[{"subProcessConfig":{"subProcessId":"SP1"},"nodes":[
                  {"id":"s","name":"S","elementType":"startEvent","connectedTo":[{"targetNode":"w"}]},
                  {"id":"w","name":"","elementType":"scriptTask","connectedTo":[{"targetNode":"e"}],
                   "inputs":[{"name":"script","value":"setVariable('a', 1, 'Integer')","variableSource":"SCRIPT"}]},
                  {"id":"e","name":"E","elementType":"endEvent","connectedTo":[]}]}]}
                """;

        List<IntermediateModelValidationError> errors = combined(json);

        assertEquals(1, errors.size(), errors.toString());
        assertEquals("w", errors.get(0).getLocation());
    }

    @Test
    void aScriptThatCannotRunInASubprocessIsReported() {
        List<IntermediateModelValidationError> errors = combined(model("setVariable('company', [name: 'x'], 'Object')", "", "setVariable('n', undefinedFunction(), 'String')"));

        assertEquals(1, errors.size(), errors.toString());
        assertTrue(errors.get(0).getError().contains("could not be evaluated"), errors.toString());
    }

    @Test
    void aNodeIdUsedByTheMainProcessAndASubprocessIsReportedOnce() {
        String json = model("setVariable('company', [name: 'x'], 'Object')", "", "def c = getVariable('company')").replace("\"id\":\"s\"", "\"id\":\"start\"")
                .replace("\"targetNode\":\"w\"}]}", "\"targetNode\":\"w\"}]}");

        List<IntermediateModelValidationError> errors = combined(json);

        assertEquals(1, errors.size(), errors.toString());
        assertEquals("start", errors.get(0).getLocation());
        assertTrue(errors.get(0).getError().contains("the main process and subprocess"), errors.toString());
    }

    @Test
    void aNodeIdUsedTwiceInOneProcessIsReported() {
        String json = model("setVariable('company', [name: 'x'], 'Object')", "", "def c = 1").replace("\"id\":\"writer\"", "\"id\":\"callSP1\"");

        List<IntermediateModelValidationError> errors = combined(json);

        assertTrue(errors.stream().anyMatch(e -> e.getError().contains("callSP1") && e.getError().contains("twice")), errors.toString());
    }


    private static String modelWithScript(String script) {
        return """
                {"nodes":[
                  {"id":"processConfig","name":"Process Config","elementType":"processConfig","connectedTo":[]},
                  {"id":"start","name":"Start","elementType":"startEvent","connectedTo":[{"targetNode":"task"}]},
                  {"id":"task","name":"Task","elementType":"scriptTask","connectedTo":[{"targetNode":"end"}],
                   "inputs":[{"name":"script","value":%s,"variableSource":"SCRIPT"}]},
                  {"id":"end","name":"End","elementType":"endEvent","connectedTo":[]}
                ]}
                """.formatted(JSONObject.quote(script));
    }

    @Test
    void aSubproblemMayReadWhatNobodyDeclaredButItsScriptsAreStillCheckedForSyntax() {
        final String ok = modelWithScript("def c = getVariable('company'); setVariable('n', c.name, 'String')");
        assertTrue(validator().validate(BpmnIntermediateModel.fromJson(new JSONObject(ok)), Set.of(), true).isEmpty());

        final String broken = modelWithScript("def c = getVariable('company'); setVariable('n', c.name, 'String'");
        assertEquals(1, validator().validate(BpmnIntermediateModel.fromJson(new JSONObject(broken)), Set.of(), true).size());
    }

    @Test
    void theSameReadIsReportedOnceTheModelIsCheckedAsAWhole() {
        final String model = modelWithScript("def c = getVariable('company'); setVariable('n', c.name, 'String')");

        assertEquals(1, validator().validate(BpmnIntermediateModel.fromJson(new JSONObject(model)), Set.of(), false).size());
    }

    @Test
    void theMergedModelMayReadAVariableWhoseFieldAGeneratedOutputReads() {
        final var output = new BpmnComponent.Variable("approval", "a field of a variable that is kept");
        output.setResolveValue("taskResult.approval");
        final var library = BpmnComponentLibrary.fullLibrary();
        library.getComponentByName("scriptTask").orElseThrow().setGeneratedOutputs(List.of(output));
        final String model = modelWithScript("def f = getVariable('taskResult.approval'); setVariable('n', 1, 'Integer')");

        final var validator = new ValidateBpmnModel(library, new BpmnGlobalVariableLibrary(List.of()));
        final var errors = validator.validate(BpmnIntermediateModel.fromJson(new JSONObject(model)), Set.of(), false);
        assertTrue(errors.isEmpty(), errors.toString());

        final String other = modelWithScript("def f = getVariable('nobodyProvidesThis'); setVariable('n', 1, 'Integer')");
        assertEquals(1, validator.validate(BpmnIntermediateModel.fromJson(new JSONObject(other)), Set.of(), false).size());
    }

    @Test
    void aSubproblemThatUsesANodeIdTwiceIsReportedNotAFailure() {
        final String duplicated = modelWithScript("setVariable('n', 1, 'Integer')").replace("\"id\":\"end\"", "\"id\":\"task\"");

        final var errors = validator().validate(BpmnIntermediateModel.fromJson(new JSONObject(duplicated)), Set.of(), true);

        assertEquals(1, errors.size(), errors.toString());
        assertTrue(errors.get(0).getError().contains("Node id 'task' is used by more than one node"), errors.toString());
    }
}
