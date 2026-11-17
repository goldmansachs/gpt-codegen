package org.rj.modelgen.bpmn.script;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.rj.modelgen.bpmn.component.globalvars.library.BpmnGlobalVariable;
import org.rj.modelgen.bpmn.component.globalvars.library.BpmnGlobalVariableLibrary;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class ScriptConversionRoundTripTest {

    private static final GroovyCanonicalConverter CONVERTER = new GroovyCanonicalConverter(globals());
    private static final ExpressionTemplateConverter TEMPLATES = new ExpressionTemplateConverter(CONVERTER);

    private static BpmnGlobalVariableLibrary globals() {
        BpmnGlobalVariable currentUserId = new BpmnGlobalVariable();
        currentUserId.setName("currentUserId");
        currentUserId.setResolveValue("runtime.currentUserId");
        BpmnGlobalVariable isProd = new BpmnGlobalVariable();
        isProd.setName("isEngineProd");
        isProd.setResolveValue("runtime.isProd()");
        BpmnGlobalVariable parseJson = new BpmnGlobalVariable();
        parseJson.setName("parseJsonString");
        parseJson.setResolveValue("engineUtils.parseJsonString(arg1)");
        BpmnGlobalVariable.GlobalVariableArgument argument = new BpmnGlobalVariable.GlobalVariableArgument();
        argument.setName("jsonString");
        parseJson.setArguments(List.of(argument));
        return new BpmnGlobalVariableLibrary(List.of(currentUserId, isProd, parseJson));
    }

    private record Case(String name, String payload, String canonical, String normalisedPayload) {
        static Case exact(String name, String payload, String canonical) {
            return new Case(name, payload, canonical, payload);
        }

        static Case normalised(String name, String payload, String canonical, String normalisedPayload) {
            return new Case(name, payload, canonical, normalisedPayload);
        }
    }

    private static final List<Case> SCRIPT_CASES = List.of(
            Case.exact("simple write", "payload.x = 123", "setVariable('x', 123, 'Integer')"),
            Case.exact("nested write with semicolon", "payload.a.b.c = 123;", "setVariable('a.b.c', 123, 'Integer');"),
            Case.exact("write reading another variable", "payload.b = payload.c + 10", "setVariable('b', getVariable('c') + 10, 'Integer')"),
            Case.exact("nested read in arithmetic", "payload.a = payload.b.c + 5", "setVariable('a', getVariable('b.c') + 5, 'Integer')"),
            Case.exact("multi-line map value", "payload.m = [a: 1,\n   b: payload.x]\nlog(payload.m)",
                    "setVariable('m', [a: 1,\n   b: getVariable('x')], 'Object')\nlog(getVariable('m'))"),
            Case.exact("read as argument", "print(payload.x.b)", "print(getVariable('x.b'))"),
            Case.exact("method call on value", "payload.record.remove(\"k\")", "getVariable('record').remove(\"k\")"),
            Case.exact("closure on value", "payload.list.each { it.status = payload.z }", "getVariable('list').each { it.status = getVariable('z') }"),
            Case.exact("conversion method", "def n = payload.s.toInteger();", "def n = getVariable('s').toInteger();"),
            Case.exact("subscript read", "x = payload.cd[-1].status", "x = getVariable('cd[-1].status')"),
            Case.exact("subscript write", "payload.cd[-1].status = \"x\"", "setVariable('cd[-1].status', \"x\", 'String')"),
            Case.exact("local identifier index", "payload.cd[i] = 5", "setVariable('cd[i]', 5, 'Integer')"),
            Case.exact("index reading payload", "payload.cd[payload.i].x", "getVariable('cd')[getVariable('i')].x"),
            Case.exact("map put", "payload.m.put(k, v)", "getVariable('m').put(k, v)"),
            Case.exact("left shift", "payload.l << v", "getVariable('l') << v"),
            Case.normalised("literal subscript on payload", "payload['lit'].x = 1", "setVariable('lit.x', 1, 'Integer')", "payload.lit.x = 1"),
            Case.exact("dynamic subscript on payload", "payload[k] = 1", "payload[k] = 1"),
            Case.normalised("safe navigation", "def k = payload?.a?.b", "def k = getVariable('a')?.b", "def k = payload.a?.b"),
            Case.normalised("safe navigation on payload only", "def k = payload?.a", "def k = getVariable('a')", "def k = payload.a"),
            Case.exact("safe navigation below payload", "def k = payload.a?.b", "def k = getVariable('a')?.b"),
            Case.exact("chained safe navigation below payload", "def k = payload.a?.b?.c", "def k = getVariable('a')?.b?.c"),
            Case.normalised("safe navigation on payload and below", "def k = payload?.a?.b?.c", "def k = getVariable('a')?.b?.c", "def k = payload.a?.b?.c"),
            Case.exact("safe navigation in a GString", "log(\"owner ${payload.a?.b}\")", "log(\"owner ${getVariable('a')?.b}\")"),
            Case.exact("braced GString", "payload.r = \"R/${payload.x}/P3D\".toString()", "setVariable('r', \"R/${getVariable('x')}/P3D\".toString(), 'Object')"),
            Case.normalised("unbraced GString", "log(\"id $payload.a.b done\")", "log(\"id ${getVariable('a.b')} done\")", "log(\"id ${payload.a.b} done\")"),
            Case.normalised("compound assignment", "payload.x += 1", "setVariable('x', getVariable('x') + 1, 'Integer')", "payload.x = payload.x + 1"),
            Case.normalised("compound with variable", "payload.a.b -= n;", "setVariable('a.b', getVariable('a.b') - n, 'Object');", "payload.a.b = payload.a.b - n;"),
            Case.normalised("compound needing parentheses", "payload.x *= a + b", "setVariable('x', getVariable('x') * (a + b), 'Object')", "payload.x = payload.x * (a + b)"),
            Case.normalised("postfix increment", "payload.x++", "setVariable('x', getVariable('x') + 1, 'Integer')", "payload.x = payload.x + 1"),
            Case.normalised("prefix increment", "++payload.x", "setVariable('x', getVariable('x') + 1, 'Integer')", "payload.x = payload.x + 1"),
            Case.normalised("spaced postfix increment", "payload.state.iteration ++", "setVariable('state.iteration', getVariable('state.iteration') + 1, 'Integer')", "payload.state.iteration = payload.state.iteration + 1"),
            Case.exact("bare payload", "logger.flush(payload)", "logger.flush(payload)"),
            Case.exact("persist by name", "logger.flush('payload')", "logger.flush('payload')"),
            Case.exact("comparison is a read", "if (payload.state.iteration == 0) { log('x') }", "if (getVariable('state.iteration') == 0) { log('x') }"),
            Case.exact("global variable", "payload.u = runtime.currentUserId", "setVariable('u', getGlobalVariable('currentUserId', []), 'Object')"),
            Case.exact("global variable with argument", "def body = engineUtils.parseJsonString(result.entity)", "def body = getGlobalVariable('parseJsonString', [result.entity])"),
            Case.exact("global method variable", "def env = runtime.isProd() ? 'prod' : 'dev'", "def env = getGlobalVariable('isEngineProd', []) ? 'prod' : 'dev'"),
            Case.exact("global in GString", "log(\"user ${runtime.currentUserId}\")", "log(\"user ${getGlobalVariable('currentUserId', [])}\")"),
            Case.exact("strings and comments untouched", "// payload.x = 1\nlog('payload.y = 2 runtime.currentUserId')", "// payload.x = 1\nlog('payload.y = 2 runtime.currentUserId')"),
            Case.normalised("chained write", "payload.a = payload.b = 5", "setVariable('a', setVariable('b', 5, 'Integer'), 'Object')", "payload.a = (payload.b = 5)"),
            Case.exact("boolean value", "payload.ok = payload.n > 3 && payload.flag", "setVariable('ok', getVariable('n') > 3 && getVariable('flag'), 'Boolean')"),
            Case.exact("list value", "payload.items = []", "setVariable('items', [], 'Array')"),
            Case.exact("float value", "payload.rate = 1.5", "setVariable('rate', 1.5, 'Float')"),
            Case.exact("string concatenation", "payload.s = 'a' + payload.b", "setVariable('s', 'a' + getVariable('b'), 'String')"),
            Case.exact("CRLF line endings", "payload.a = 1\r\npayload.b = payload.a\r\n", "setVariable('a', 1, 'Integer')\r\nsetVariable('b', getVariable('a'), 'Object')\r\n"),
            Case.exact("tab indentation", "if (x) {\n\tpayload.t = 1\n}", "if (x) {\n\tsetVariable('t', 1, 'Integer')\n}"),
            Case.exact("method declared in script", "def createMap(key, value) {\n    [(key): value]\n}\npayload.changeData.impactedAssets << createMap(\"type\", payload.recordId)",
                    "def createMap(key, value) {\n    [(key): value]\n}\ngetVariable('changeData.impactedAssets') << createMap(\"type\", getVariable('recordId'))"),
            Case.exact("value on the next line", "payload.x =\n    5", "setVariable('x',\n    5, 'Integer')"),
            Case.exact("parenthesised value", "payload.x = (payload.a + 1)", "setVariable('x', (getVariable('a') + 1), 'Integer')"),
            Case.exact("parenthesised bare read", "def v = (payload.a)", "def v = (getVariable('a'))"),
            Case.exact("elvis operator", "payload.a = payload.x ?: payload.y", "setVariable('a', getVariable('x') ?: getVariable('y'), 'Object')"),
            Case.exact("postfix increment used as a value is left unconverted", "def old = payload.x++", "def old = payload.x++"),
            Case.exact("emoji before a same-line payload reference", "def e = '😀'; payload.x = 1", "def e = '😀'; setVariable('x', 1, 'Integer')")
    );

    @TestFactory
    Stream<DynamicTest> scriptsConvertToCanonicalAndBack() {
        return SCRIPT_CASES.stream().map(c -> DynamicTest.dynamicTest(c.name(), () -> {
            Optional<String> canonical = CONVERTER.toCanonical(c.payload());
            assertTrue(canonical.isPresent(), "script should parse: " + c.payload());
            assertTrue(GroovyCanonicalConverter.parses(canonical.get()), "canonical form should parse: " + canonical.get());
            assertEquals(c.canonical(), canonical.get(), "canonical form");
            String payload = CONVERTER.toPayload(canonical.get());
            assertTrue(GroovyCanonicalConverter.parses(payload), "converted-back payload form should parse: " + payload);
            assertEquals(c.normalisedPayload(), payload, "payload form");
        }));
    }

    @Test
    void unparsableScriptIsNotConverted() {
        assertTrue(CONVERTER.toCanonical("payload.x = (").isEmpty());
    }

    @Test
    void unparsableCanonicalFallsBackToCallScanner() {
        // The scanner always parenthesises a setVariable rewrite; that is still valid Groovy as a statement.
        assertEquals("if (payload.a { (payload.x = payload.y + \"${payload.z}\") }",
                CONVERTER.toPayload("if (getVariable('a') { setVariable('x', getVariable('y') + \"${getVariable('z')}\", 'Object') }", ReadResolver.PAYLOAD));
    }

    @Test
    void callScannerWrapsSetVariableUsedAsAValue() {
        // The unbalanced trailing "{" forces the call-scanner fallback path.
        assertEquals("foo((payload.a = 1)) {",
                CONVERTER.toPayload("foo(setVariable('a', 1, 'Integer')) {", ReadResolver.PAYLOAD));
    }

    @Test
    void forwardHonoursSourceNodeArgumentAndWrapsNestedWrites() {
        assertEquals("def v = payload.a.b", CONVERTER.toPayload("def v = getVariable('a.b', 'Activity_1')"));
        assertEquals("return (payload.a = 1)", CONVERTER.toPayload("return setVariable('a', 1, 'Integer')"));
        assertEquals("payload.cd[-1].status = 'x'", CONVERTER.toPayload("setVariable('payload.cd[-1].status', 'x', 'String')"));
    }

    @Test
    void forwardUsesReadResolver() {
        ReadResolver resolver = path -> path.equals("reasonCode") ? "taskCompletionPayload.reasonCode" : "payload." + path;
        assertEquals("if (taskCompletionPayload.reasonCode == 'OK') { payload.done = true }",
                CONVERTER.toPayload("if (getVariable('reasonCode') == 'OK') { setVariable('done', true, 'Boolean') }", resolver));
    }

    @Test
    void generatedOutputsAreMappedByName() {
        var outputs = Map.of("reasonCode", "taskCompletionPayload.reasonCode", "completionPayload", "taskCompletionPayload.completionPayload");
        assertEquals("if (getVariable('reasonCode') == 'COMPLETE') { setVariable('changeData', getVariable('completionPayload.form'), 'Object') }",
                CONVERTER.mapGeneratedOutputs("if (taskCompletionPayload.reasonCode == 'COMPLETE') { setVariable('changeData', taskCompletionPayload.completionPayload.form, 'Object') }", outputs).orElseThrow());
        assertEquals("log(taskCompletionPayload.taskUniqueRef)", CONVERTER.mapGeneratedOutputs("log(taskCompletionPayload.taskUniqueRef)", outputs).orElseThrow());
    }

    @Test
    void referencesAreExtractedInSourceOrder() {
        var references = CONVERTER.references("setVariable('a.b', getVariable('c[-1].d', 'Node_1') + 1, 'Integer')\nlog(getVariable('e'))");
        assertEquals(List.of(
                VariableReference.write("a.b", "Integer"),
                VariableReference.read("c[-1].d", "Node_1"),
                VariableReference.read("e", null)), references);
        assertEquals("c", references.get(1).root());
    }

    @Test
    void rootsWrittenInPlace_onlyCountsActualMutationsNotPlainReads() {
        assertEquals(Set.of("m"), CONVERTER.rootsWrittenInPlace("getVariable('m').put('k', 'v')"));
        assertEquals(Set.of("m"), CONVERTER.rootsWrittenInPlace("getVariable('m').addAll(other)"));
        assertEquals(Set.of("l"), CONVERTER.rootsWrittenInPlace("getVariable('l') << 'x'"));
        assertEquals(Set.of("m"), CONVERTER.rootsWrittenInPlace("getVariable('m').status = 'done'"));
        assertEquals(Set.of("l"), CONVERTER.rootsWrittenInPlace("getVariable('l')[0] = 'x'"));
        assertEquals(Set.of(), CONVERTER.rootsWrittenInPlace("log(getVariable('m'))"));
        assertEquals(Set.of(), CONVERTER.rootsWrittenInPlace("def x = getVariable('m').status"));
    }

    @Test
    void retryScriptRoundTripsExactly() {
        String script = """
                payload.changeData.remove("availability")

                if(payload.state.iteration){
                }
                else{
                   payload.state.iteration == 0
                }
                if(payload.state.iteration == 0){
                payload.retryData = payload.changeData
                }

                logger.flush('payload')""";
        String canonical = CONVERTER.toCanonical(script).orElseThrow();
        assertEquals("""
                getVariable('changeData').remove("availability")

                if(getVariable('state.iteration')){
                }
                else{
                   getVariable('state.iteration') == 0
                }
                if(getVariable('state.iteration') == 0){
                setVariable('retryData', getVariable('changeData'), 'Object')
                }

                logger.flush('payload')""", canonical);
        assertEquals(script, CONVERTER.toPayload(canonical));
    }

    @Test
    void outputScriptRoundTripsExactly() {
        String script = """
                payload.record = result

                //Remove data we do not need
                payload.record.remove("usage")
                payload.record.remove("notes")

                payload.recordId = payload.id

                payload.state = [iteration: 0]

                logger.flush("payload")""";
        String canonical = CONVERTER.toCanonical(script).orElseThrow();
        assertTrue(canonical.startsWith("setVariable('record', result, 'Object')\n\n//Remove data we do not need\ngetVariable('record').remove(\"usage\")"), canonical);
        assertTrue(canonical.endsWith("setVariable('state', [iteration: 0], 'Object')\n\nlogger.flush(\"payload\")"), canonical);
        assertEquals(script, CONVERTER.toPayload(canonical));
    }

    private record TemplateCase(String name, String raw, String canonical, boolean condition) { }

    private static final List<TemplateCase> TEMPLATE_CASES = List.of(
            new TemplateCase("whole value read", "${payload.state.task.reminder}", "getVariable('state.task.reminder')", false),
            new TemplateCase("path segment", "data/app/record/${payload.id}", "data/app/record/getVariable('id')", false),
            new TemplateCase("two segments", "Update details for:  ${payload.record.componentName} (${payload.record.id})",
                    "Update details for:  getVariable('record.componentName') (getVariable('record.id'))", false),
            new TemplateCase("non-payload segment", "/base/${env.name()}/files",
                    "/base/${env.name()}/files", false),
            new TemplateCase("computed segment", "Total ${payload.a + 1}", "Total ${getVariable('a') + 1}", false),
            new TemplateCase("global segment", "${runtime.currentUserId}", "getGlobalVariable('currentUserId', [])", false),
            new TemplateCase("text fused directly onto a template with no separator", "Inspect REQ${payload.requestId}",
                    "Inspect REQ${getVariable('requestId')}", false),
            new TemplateCase("template fused onto preceding text after a dot", "file.${payload.ext}",
                    "file.${getVariable('ext')}", false),
            new TemplateCase("template fused directly onto trailing text with no separator", "${payload.version}-final",
                    "getVariable('version')-final", false),
            new TemplateCase("literal text with payload", "payload.state.task.assignee", "payload.state.task.assignee", false),
            new TemplateCase("condition", "${payload.content != null && payload.content.rollbackVersion != null}",
                    "getVariable('content') != null && getVariable('content.rollbackVersion') != null", true),
            new TemplateCase("constant condition", "${true}", "true", true),
            new TemplateCase("generated output condition", "${taskCompletionPayload.reasonCode == \"ABANDON\"}",
                    "taskCompletionPayload.reasonCode == \"ABANDON\"", true),
            new TemplateCase("JUEL condition", "${empty payload.items}", "empty getVariable('items')", true),
            // Groovy command-chain parsing accepts "a eq b" as "a(eq).b" instead of failing, so JUEL eq needs its own detection.
            new TemplateCase("JUEL eq condition", "${payload.status eq 'DONE'}", "getVariable('status') eq 'DONE'", true),
            new TemplateCase("JUEL eq/and condition", "${payload.x eq 'foo' and payload.y eq 'bar'}",
                    "getVariable('x') eq 'foo' and getVariable('y') eq 'bar'", true),
            // The text fallback has no AST, so globals must be matched by their resolveValue text.
            new TemplateCase("JUEL eq condition reading a global", "${runtime.currentUserId eq payload.owner}",
                    "getGlobalVariable('currentUserId', []) eq getVariable('owner')", true)
    );

    @TestFactory
    Stream<DynamicTest> expressionsConvertToCanonicalAndBack() {
        return TEMPLATE_CASES.stream().map(c -> DynamicTest.dynamicTest(c.name(), () -> {
            String canonical = c.condition() ? TEMPLATES.conditionToCanonical(c.raw()) : TEMPLATES.toCanonical(c.raw());
            assertEquals(c.canonical(), canonical, "canonical form");
            String payload = c.condition() ? TEMPLATES.conditionToPayload(canonical, ReadResolver.PAYLOAD) : TEMPLATES.toPayload(canonical, ReadResolver.PAYLOAD);
            assertEquals(c.raw(), payload, "payload form");
        }));
    }

    private static GroovyCanonicalConverter overlappingGlobalsConverter() {
        BpmnGlobalVariable user = new BpmnGlobalVariable();
        user.setName("currentUser");
        user.setResolveValue("runtime.user");
        BpmnGlobalVariable userId = new BpmnGlobalVariable();
        userId.setName("currentUserIdentifier");
        userId.setResolveValue("runtime.user.id");
        return new GroovyCanonicalConverter(new BpmnGlobalVariableLibrary(List.of(user, userId)));
    }

    @Test
    void overlappingGlobalResolveValuesConvertTheOutermostMatchInJuel() {
        ExpressionTemplateConverter templates = new ExpressionTemplateConverter(overlappingGlobalsConverter());

        String canonical = templates.conditionToCanonical("${runtime.user.id eq payload.owner and runtime.user ne null}");

        assertEquals("getGlobalVariable('currentUserIdentifier', []) eq getVariable('owner') and getGlobalVariable('currentUser', []) ne null", canonical);
    }

    @Test
    void overlappingGlobalResolveValuesConvertTheOutermostMatch() {
        GroovyCanonicalConverter converter = overlappingGlobalsConverter();

        String script = "def id = runtime.user.id\ndef u = runtime.user\npayload.a = id";
        String canonical = converter.toCanonical(script).orElseThrow();

        assertEquals("def id = getGlobalVariable('currentUserIdentifier', [])\ndef u = getGlobalVariable('currentUser', [])\nsetVariable('a', id, 'Object')", canonical);
        assertEquals(script, converter.toPayload(canonical));
    }

    @Test
    void llmStyleExpressionTextIsInterpolated() {
        assertEquals("Value is ${payload.x} for ${runtime.currentUserId}",
                TEMPLATES.toPayload("Value is getVariable('x') for getGlobalVariable('currentUserId', [])", ReadResolver.PAYLOAD));
        assertEquals("REQ.${payload.requestId}", TEMPLATES.toPayload("REQ.getVariable('requestId')", ReadResolver.PAYLOAD));
        assertEquals("${execution.getVariable('x')}", TEMPLATES.toPayload("${execution.getVariable('x')}", ReadResolver.PAYLOAD));
        assertEquals("REQ_${payload.requestId}", TEMPLATES.toPayload("REQ_getVariable('requestId')", ReadResolver.PAYLOAD));
        assertEquals("${payload.a > 5}", TEMPLATES.conditionToPayload("getVariable('a') > 5", ReadResolver.PAYLOAD));
        assertEquals("${payload.a > 5}", TEMPLATES.conditionToPayload("${getVariable('a') > 5}", ReadResolver.PAYLOAD));
    }
}
