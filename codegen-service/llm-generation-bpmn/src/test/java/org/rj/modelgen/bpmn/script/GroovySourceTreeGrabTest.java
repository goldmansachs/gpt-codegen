package org.rj.modelgen.bpmn.script;

import groovy.lang.GroovyShell;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

// Scripts come from an LLM or a user's BPMN, so compiling one must never trigger dependency resolution.
class GroovySourceTreeGrabTest {

    private static final String[] GRAB_SPELLINGS = {
            "@Grab('org.example:not-a-real-artifact:1.0')\nimport java.util.List\nprint(payload.x)",
            "@groovy.lang.Grab('org.example:not-a-real-artifact:1.0')\nimport java.util.List\nprint(payload.x)",
            "import groovy.lang.Grab as G\n@G('org.example:not-a-real-artifact:1.0')\nimport java.util.List\nprint(payload.x)",
            "@Grapes([@Grab('org.example:not-a-real-artifact:1.0')])\nimport java.util.List\nprint(payload.x)"};

    @Test
    void everyCompileEntryPointIgnoresGrabInEverySpelling() {
        for (String script : GRAB_SPELLINGS) {
            assertDoesNotThrow(() -> SafeGroovyCompiler.parse(script), script);
            assertDoesNotThrow(() -> new GroovyShell(SafeGroovyCompiler.configuration()).parse(script), script);
            assertTrue(assertDoesNotThrow(() -> GroovySourceTree.parse(script), script).isPresent(), script);
        }
    }

    @Test
    void aGrabWouldHaveBeenResolvedByAnUnguardedCompile() {
        String script = GRAB_SPELLINGS[0];

        assertThrows(Throwable.class, () -> new GroovyShell().parse(script));
    }

    @Test
    void aScriptWithoutGrabStillParses() {
        assertTrue(GroovySourceTree.parse("def a = payload.b + 1").isPresent());
    }
}
