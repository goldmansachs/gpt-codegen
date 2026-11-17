package org.rj.modelgen.bpmn.script;

import static org.rj.modelgen.bpmn.script.GroovyTokenScanner.*;

/**
 * Rewrites calls by name with balanced-parenthesis matching, ignoring occurrences inside string literals and
 * comments.
 */
public final class ScriptCalls {

    private ScriptCalls() {
    }

    /**
     * Replaces every {@code callee(args)} with {@code replacement(args)}. The callee may contain spaces
     * (e.g. {@code throw new Exception}) but must not directly follow an identifier character or a dot.
     */
    public static String replaceCall(String text, String callee, String replacement) {
        if (text == null || callee == null || replacement == null || !text.contains(callee)) return text;
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < text.length()) {
            int skipped = skipLiteralOrComment(text, i);
            if (skipped != i) {
                out.append(text, i, skipped);
                i = skipped;
                continue;
            }
            if (text.startsWith(callee, i) && (i == 0 || (!isIdentifierPart(text.charAt(i - 1)) && text.charAt(i - 1) != '.'))) {
                int open = skipWhitespace(text, i + callee.length());
                boolean calleeEndsCleanly = i + callee.length() >= text.length() || !isIdentifierPart(text.charAt(i + callee.length()));
                if (calleeEndsCleanly && open < text.length() && text.charAt(open) == '(') {
                    int close = matchingBracket(text, open);
                    if (close > 0) {
                        out.append(replacement).append(text, open, close + 1);
                        i = close + 1;
                        continue;
                    }
                }
            }
            out.append(text.charAt(i));
            i++;
        }
        return out.toString();
    }

    /**
     * Replaces every {@code callee(args)} with {@code template}, where {@code $1} stands for the argument text, or
     * {@code emptyArgsDefault} for {@code callee()}.
     */
    public static String replaceCallWithTemplate(String text, String callee, String template, String emptyArgsDefault) {
        if (text == null || callee == null || template == null || !text.contains(callee)) return text;
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < text.length()) {
            int skipped = skipLiteralOrComment(text, i);
            if (skipped != i) {
                out.append(text, i, skipped);
                i = skipped;
                continue;
            }
            if (text.startsWith(callee, i) && (i == 0 || (!isIdentifierPart(text.charAt(i - 1)) && text.charAt(i - 1) != '.'))) {
                int open = skipWhitespace(text, i + callee.length());
                if (open < text.length() && text.charAt(open) == '(') {
                    int close = matchingBracket(text, open);
                    if (close > 0) {
                        String args = text.substring(open + 1, close).strip();
                        out.append(template.replace("$1", args.isEmpty() ? emptyArgsDefault : args));
                        i = close + 1;
                        continue;
                    }
                }
            }
            out.append(text.charAt(i));
            i++;
        }
        return out.toString();
    }
}
