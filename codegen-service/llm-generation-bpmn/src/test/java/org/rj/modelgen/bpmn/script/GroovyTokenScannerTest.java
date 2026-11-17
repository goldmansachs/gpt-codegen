package org.rj.modelgen.bpmn.script;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.rj.modelgen.bpmn.script.GroovyTokenScanner.matchingBracket;
import static org.rj.modelgen.bpmn.script.GroovyTokenScanner.skipLiteralOrComment;
import static org.rj.modelgen.bpmn.script.GroovyTokenScanner.splitArguments;

class GroovyTokenScannerTest {

    @Test
    void skipsASlashyRegexContainingAnEscapedCloseParen() {
        String text = "s.replaceAll(/\\)/, '')";
        int open = text.indexOf('(');
        assertEquals(text.length() - 1, matchingBracket(text, open),
                "the ')' inside the regex must not be counted as the call's closing paren");
        assertEquals(List.of("/\\)/", " ''"),
                splitArguments(text, open + 1, text.length() - 1).stream().map(p -> text.substring(p[0], p[1])).toList());
    }

    @Test
    void skipsADollarSlashyRegexContainingAnUnescapedSlash() {
        String text = "s.replaceAll($/a)/b/$, '')";
        int open = text.indexOf('(');
        assertEquals(text.length() - 1, matchingBracket(text, open));
    }

    @Test
    void aBareSlashAfterAnOperandIsDivisionNotARegex() {
        String text = "(a / b)";
        assertEquals(1, skipLiteralOrComment(text, 1), "a value is not itself a literal to skip");
        assertEquals(text.length() - 1, matchingBracket(text, 0),
                "division must not be mistaken for an unterminated regex that swallows the rest of the text");
    }

    @Test
    void aSlashRightAfterAnOpenParenStartsARegex() {
        String text = "(/x/)";
        int closingSlash = text.indexOf("/)") + 1;
        assertEquals(closingSlash, skipLiteralOrComment(text, 1));
    }

    @Test
    void aNestedSlashyRegexDoesNotTruncateTheExtractedArgument() {
        String script = "throw(s.replaceAll(/\\)/, '') + \" bad\")";

        String resolved = ScriptCalls.replaceCallWithTemplate(script, "throw", "errorMessagePlaceholder = $1", "\"\"");

        assertEquals("errorMessagePlaceholder = s.replaceAll(/\\)/, '') + \" bad\"", resolved);
    }
}
