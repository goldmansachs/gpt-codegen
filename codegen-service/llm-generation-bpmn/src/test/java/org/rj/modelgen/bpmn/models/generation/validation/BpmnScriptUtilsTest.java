package org.rj.modelgen.bpmn.models.generation.validation;

import org.junit.jupiter.api.Test;
import org.rj.modelgen.bpmn.component.BpmnComponent;
import org.rj.modelgen.bpmn.component.BpmnComponentLibrary;
import org.rj.modelgen.bpmn.component.common.BpmnComponentInputSourceType;
import org.rj.modelgen.bpmn.component.globalvars.library.BpmnGlobalVariable;
import org.rj.modelgen.bpmn.component.globalvars.library.BpmnGlobalVariableLibrary;
import org.rj.modelgen.bpmn.intrep.model.assets.BpmnModelAssets;
import org.rj.modelgen.bpmn.intrep.model.assets.ElementNodeUnresolvedInput;
import org.rj.modelgen.bpmn.intrep.model.ElementNodeInput;
import org.rj.modelgen.bpmn.script.ReadResolver;
import org.rj.modelgen.llm.component.ComponentInputResolutionStrategy;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class BpmnScriptUtilsTest {

    private static BpmnGlobalVariableLibrary currentUserIdLibrary() {
        BpmnGlobalVariable currentUserId = new BpmnGlobalVariable();
        currentUserId.setName("currentUserId");
        currentUserId.setResolveValue("engineContext.currentUserId");
        return new BpmnGlobalVariableLibrary(List.of(currentUserId));
    }

    @Test
    public void reverseThenForwardResolution_roundTripsGlobalVariableExpression() {
        BpmnGlobalVariableLibrary globalVariableLibrary = currentUserIdLibrary();
        BpmnComponentLibrary componentLibrary = BpmnComponentLibrary.fullLibrary();
        BpmnComponent.InputVariable definition = new BpmnComponent.InputVariable("taskName", "");
        definition.setAllowedInputSourceTypes(List.of(BpmnComponentInputSourceType.CONSTANT, BpmnComponentInputSourceType.EXPRESSION));

        String original = "${engineContext.currentUserId}";
        ElementNodeInput input = ElementNodeInput.createConstant("taskName", original);
        BpmnScriptUtils.formatInputValue(input, definition, componentLibrary, globalVariableLibrary);

        assertEquals("getGlobalVariable('currentUserId', [])", input.getValue());
        assertEquals("EXPRESSION", input.getVariableSource());
        assertEquals(original, input.getRawValue());
        assertEquals(original, BpmnScriptUtils.resolveExpression(input.getValue(), "taskName", globalVariableLibrary, ReadResolver.PAYLOAD));
    }

    @Test
    public void applyIsProvidedToAllInputs_disambiguatesRepeatedInputsWithoutAStableId() {
        ElementNodeInput first = ElementNodeInput.createConstant("tag", "a");
        ElementNodeInput second = ElementNodeInput.createConstant("tag", "b");

        BpmnModelAssets modelAssets = new BpmnModelAssets();
        modelAssets.setUnresolvedInputs(List.of(
                new ElementNodeUnresolvedInput("Task_1", "userTask", "tag", "tag", "a", null, "tag", ComponentInputResolutionStrategy.USER_REQUIRED)));

        BpmnScriptUtils.applyIsProvidedToAllInputs("Task_1", List.of(first, second), modelAssets, null, null);

        assertEquals(Boolean.FALSE, first.getIsProvided());
        assertEquals(Boolean.TRUE, second.getIsProvided());
    }

    @Test
    public void oneLineScriptStaysAScript() {
        BpmnComponent.InputVariable definition = new BpmnComponent.InputVariable("script", "");
        definition.setAllowedInputSourceTypes(List.of(BpmnComponentInputSourceType.SCRIPT));
        ElementNodeInput input = ElementNodeInput.createExpression("script", "payload.state.iteration ++");

        BpmnScriptUtils.formatInputValue(input, definition, BpmnComponentLibrary.fullLibrary(), currentUserIdLibrary());

        assertEquals("SCRIPT", input.getVariableSource());
        assertEquals("setVariable('state.iteration', getVariable('state.iteration') + 1, 'Integer')", input.getValue());
    }

    @Test
    public void unparsableScriptIsKeptAndMarked() {
        BpmnComponent.InputVariable definition = new BpmnComponent.InputVariable("script", "");
        definition.setAllowedInputSourceTypes(List.of(BpmnComponentInputSourceType.SCRIPT));
        ElementNodeInput input = ElementNodeInput.createScript("script", "payload.x = (");

        BpmnScriptUtils.formatInputValue(input, definition, BpmnComponentLibrary.fullLibrary(), currentUserIdLibrary());

        assertEquals("payload.x = (", input.getValue());
        assertTrue(input.isRawPassthrough());
    }

    @Test
    public void errorThrowsFollowTheLibraryConvention() {
        BpmnComponent.InputVariable definition = new BpmnComponent.InputVariable("script", "");
        definition.setAllowedInputSourceTypes(List.of(BpmnComponentInputSourceType.SCRIPT));
        ElementNodeInput input = ElementNodeInput.createScript("script", "if (!payload.ok) { throw new Exception(\"bad (input)\") }");

        BpmnScriptUtils.formatInputValue(input, definition, BpmnComponentLibrary.fullLibrary(), currentUserIdLibrary());

        assertEquals("if (!getVariable('ok')) { throw(\"bad (input)\") }", input.getValue());
        assertEquals("if (!payload.ok) { throw new Exception(\"bad (input)\") }",
                BpmnScriptUtils.resolveScript(input.getValue(), currentUserIdLibrary(), ReadResolver.PAYLOAD, "throw new Exception"));
    }

    @Test
    public void messagelessThrowSurvivesTheCanonicalRoundTrip() {
        BpmnComponent.InputVariable definition = new BpmnComponent.InputVariable("script", "");
        definition.setAllowedInputSourceTypes(List.of(BpmnComponentInputSourceType.SCRIPT));
        ElementNodeInput input = ElementNodeInput.createScript("script", "if (!payload.ok) { throw new Exception() }");

        BpmnScriptUtils.formatInputValue(input, definition, BpmnComponentLibrary.fullLibrary(), currentUserIdLibrary());

        assertEquals("if (!getVariable('ok')) { throw() }", input.getValue());
        assertEquals("if (!payload.ok) { throw new Exception() }",
                BpmnScriptUtils.resolveScript(input.getValue(), currentUserIdLibrary(), ReadResolver.PAYLOAD, "throw new Exception"));
    }

    // The template is used for parse validation, and "x = " with no message would not parse.
    @Test
    public void resolveErrorThrowsDefaultsAMessagelessThrowToAnEmptyStringLiteral() {
        assertEquals("errorMessagePlaceholder = \"\"",
                BpmnScriptUtils.resolveErrorThrows("throw()", "errorMessagePlaceholder = $1"));
    }

    // --- stripQuotes ---

    @Test
    public void stripQuotes_removesAMatchingQuotePair() {
        assertEquals("hi", BpmnScriptUtils.stripQuotes("\"hi\""));
        assertEquals("hi", BpmnScriptUtils.stripQuotes("'hi'"));
    }

    @Test
    public void stripQuotes_leavesALoneQuoteCharacterUnchanged() {
        assertEquals("\"", BpmnScriptUtils.stripQuotes("\""));
        assertEquals("'", BpmnScriptUtils.stripQuotes("'"));
    }

    // --- escapeGroovy ---

    @Test
    public void escapeGroovy_escapesBackslashQuoteAndDollarInThatOrder() {
        String input = "say \"hi\" then $x \\ done";
        String expected = "say \\\"hi\\\" then \\$x \\\\ done";
        assertEquals(expected, BpmnScriptUtils.escapeGroovy(input));
    }

    @Test
    public void escapeGroovy_nullBecomesEmptyString() {
        assertEquals("", BpmnScriptUtils.escapeGroovy(null));
    }

    // --- escapeGroovyWithSafeInterpolation ---

    @Test
    public void safeInterpolation_leavesDottedPathInterpolationLive() {
        assertEquals("Hi ${payload.name}!",
                BpmnScriptUtils.escapeGroovyWithSafeInterpolation("Hi ${payload.name}!"));
    }

    @Test
    public void safeInterpolation_leavesNonDottedPathExpressionInert() {
        // "1+1" doesn't match the safe dotted-identifier pattern, so it must stay escaped (inert).
        assertEquals("Result: \\${1+1}",
                BpmnScriptUtils.escapeGroovyWithSafeInterpolation("Result: ${1+1}"));
    }

    @Test
    public void safeInterpolation_stillEscapesQuotesOutsideInterpolation() {
        assertEquals("say \\\"hi\\\" ${payload.x}",
                BpmnScriptUtils.escapeGroovyWithSafeInterpolation("say \"hi\" ${payload.x}"));
    }

    // --- escapeGroovyAsExpression ---

    @Test
    public void asExpression_leavesAnyInterpolationLiveRegardlessOfContent() {
        assertEquals("App-${env}", BpmnScriptUtils.escapeGroovyAsExpression("App-${env}"));
        assertEquals("App-${1+1}", BpmnScriptUtils.escapeGroovyAsExpression("App-${1+1}"));
    }

    @Test
    public void asExpression_stillEscapesQuotesOutsideInterpolation() {
        assertEquals("${x}\\\"y", BpmnScriptUtils.escapeGroovyAsExpression("${x}\"y"));
    }

    @Test
    public void resolveBareExpression_rendersReadsWithoutInterpolation() {
        BpmnGlobalVariableLibrary globalVariableLibrary = currentUserIdLibrary();
        ReadResolver generatedOutputs = path -> "reasonCode".equals(path) ? "payload.decision.reasonCode" : "payload." + path;

        assertEquals("payload.requestId", BpmnScriptUtils.resolveBareExpression("getVariable('requestId')", globalVariableLibrary, ReadResolver.PAYLOAD));
        assertEquals("payload.requestId", BpmnScriptUtils.resolveBareExpression("${payload.requestId}", globalVariableLibrary, ReadResolver.PAYLOAD));
        assertEquals("payload.decision.reasonCode", BpmnScriptUtils.resolveBareExpression("getVariable('reasonCode')", globalVariableLibrary, generatedOutputs));
        assertEquals("payload.requestId", BpmnScriptUtils.resolveBareExpression("\"${getVariable('requestId')}\"", globalVariableLibrary, ReadResolver.PAYLOAD));
        assertEquals("'active'", BpmnScriptUtils.resolveBareExpression("'active'", globalVariableLibrary, ReadResolver.PAYLOAD));
        assertEquals("${payload.requestId}", BpmnScriptUtils.resolveExpression("getVariable('requestId')", "parameterExpression", globalVariableLibrary, ReadResolver.PAYLOAD));
    }

    @Test
    public void formatInputValue_readsABareExpressionBackAsAGetVariableAndRoundTrips() {
        BpmnGlobalVariableLibrary globalVariableLibrary = currentUserIdLibrary();
        ElementNodeInput input = ElementNodeInput.createConstant("parameterExpression", "payload.requestId");

        BpmnScriptUtils.formatInputValue(input, null, true, BpmnComponentLibrary.fullLibrary(), globalVariableLibrary);

        assertEquals("getVariable('requestId')", input.getValue());
        assertEquals("EXPRESSION", input.getVariableSource());
        assertEquals("payload.requestId", input.getRawValue());
        assertEquals("payload.requestId", BpmnScriptUtils.resolveBareExpression(input.getValue(), globalVariableLibrary, ReadResolver.PAYLOAD));
    }
}
