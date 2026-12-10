package org.rj.modelgen.bpmn.script;

import java.util.Map;
import java.util.Optional;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.rj.modelgen.bpmn.script.GroovyCanonicalConverter.*;

/**
 * Converts EXPRESSION templates. A {@code ${...}} segment that is exactly one read loses its braces
 * ({@code ${payload.a.b}} becomes {@code getVariable('a.b')}); other segments keep them. Literal text is never
 * rewritten. Conditions are a single segment by convention, so their outer braces are removed and re-added once.
 */
public final class ExpressionTemplateConverter {

    private static final Pattern PAYLOAD_PATH = Pattern.compile("(?<![\\w.$])payload((?:\\.[A-Za-z_$][\\w$]*)+)");

    // Groovy command-chain parsing silently misparses JUEL "a eq b" as "a(eq).b" instead of failing, so segments with JUEL operators must skip the AST pass.
    private static final Pattern JUEL_OPERATOR = Pattern.compile("\\b(eq|ne|lt|gt|le|ge|and|or|not)\\b");

    private final GroovyCanonicalConverter groovy;

    public ExpressionTemplateConverter(GroovyCanonicalConverter groovy) {
        this.groovy = groovy;
    }

    public String toCanonical(String template) {
        return mapSegments(template, this::innerToCanonical);
    }

    public static String mapSegments(String template, UnaryOperator<String> segmentMapper) {
        if (template == null || !template.contains("${")) return template;
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < template.length()) {
            int open = template.indexOf("${", i);
            int close = open < 0 ? -1 : GroovyTokenScanner.matchingBracket(template, open + 1);
            if (open < 0 || close < 0) {
                out.append(template, i, template.length());
                break;
            }
            out.append(template, i, open);
            String converted = segmentMapper.apply(template.substring(open + 2, close));
            // Braces stay after an identifier char or '.': "REQgetVariable(..)" would read as one identifier and
            // "file.getVariable(..)" as a method call on file, so neither would convert back.
            boolean fusesWithPrecedingText = open > 0
                    && (isIdentifierChar(template.charAt(open - 1)) || template.charAt(open - 1) == '.');
            out.append(!fusesWithPrecedingText && isSingleRead(converted) ? converted : "${" + converted + "}");
            i = close + 1;
        }
        return out.toString();
    }

    public String conditionToCanonical(String expression) {
        if (expression == null) return null;
        if (expression.startsWith("${") && GroovyTokenScanner.matchingBracket(expression, 1) == expression.length() - 1) {
            return innerToCanonical(expression.substring(2, expression.length() - 1));
        }
        return toCanonical(expression);
    }

    /** The reverse of {@link #bareToPayload}: a bare expression such as {@code payload.requestId} becomes {@code getVariable('requestId')}. */
    public String bareToCanonical(String expression) {
        if (expression == null || expression.isBlank()) return expression;
        return innerToCanonical(withoutOuterTemplate(expression));
    }

    public String toPayload(String canonical, ReadResolver reads) {
        if (canonical == null || canonical.isEmpty()) return canonical;
        ReadResolver resolver = reads == null ? ReadResolver.PAYLOAD : reads;
        CanonicalCallScanner scanner = new CanonicalCallScanner(groovy, resolver);
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < canonical.length()) {
            if (canonical.startsWith("${", i)) {
                int close = GroovyTokenScanner.matchingBracket(canonical, i + 1);
                if (close > 0) {
                    out.append("${").append(innerToPayload(canonical.substring(i + 2, close), resolver)).append('}');
                    i = close + 1;
                    continue;
                }
            }
            Map.Entry<String, Integer> call = scanner.convertReadCallAt(canonical, i, canonical.length());
            if (call != null) {
                out.append("${").append(call.getKey()).append('}');
                i = call.getValue();
                continue;
            }
            out.append(canonical.charAt(i));
            i++;
        }
        return out.toString();
    }

    /**
     * Converts an expression that is written bare rather than as a template, because the consumer wraps it in
     * {@code ${...}} itself. An outer {@code ${...}} the value already carries is removed.
     */
    public String bareToPayload(String canonical, ReadResolver reads) {
        if (canonical == null || canonical.isBlank()) return canonical;
        return innerToPayload(withoutOuterTemplate(canonical), reads == null ? ReadResolver.PAYLOAD : reads);
    }

    // A whole-value template is unwrapped even when the LLM quoted it; any other quoted value is a string literal and keeps its quotes.
    private static String withoutOuterTemplate(String expression) {
        String stripped = expression.strip();
        boolean quoted = stripped.length() > 1 && (stripped.charAt(0) == '"' || stripped.charAt(0) == '\'') && stripped.charAt(0) == stripped.charAt(stripped.length() - 1);
        String unquoted = quoted ? stripped.substring(1, stripped.length() - 1).strip() : stripped;
        boolean wrapped = unquoted.startsWith("${") && GroovyTokenScanner.matchingBracket(unquoted, 1) == unquoted.length() - 1;
        return wrapped ? unquoted.substring(2, unquoted.length() - 1) : stripped;
    }

    public String conditionToPayload(String canonical, ReadResolver reads) {
        if (canonical == null || canonical.isBlank()) return canonical;
        if (canonical.contains("${")) return toPayload(canonical, reads);
        return "${" + innerToPayload(canonical, reads == null ? ReadResolver.PAYLOAD : reads) + "}";
    }

    private String innerToPayload(String inner, ReadResolver reads) {
        if (hasJuelOperatorOutsideLiterals(inner)) return new CanonicalCallScanner(groovy, reads).convert(inner);
        return groovy.toPayload(inner, reads);
    }

    private String innerToCanonical(String inner) {
        if (hasJuelOperatorOutsideLiterals(inner)) return rewritePayloadPaths(inner);
        Optional<String> converted = groovy.toCanonical(inner);
        if (converted.isPresent()) return converted.get();
        return rewritePayloadPaths(inner);
    }

    private static boolean hasJuelOperatorOutsideLiterals(String text) {
        int i = 0;
        int segmentStart = 0;
        while (i < text.length()) {
            int skipped = GroovyTokenScanner.skipLiteralOrComment(text, i);
            if (skipped != i) {
                if (JUEL_OPERATOR.matcher(text.substring(segmentStart, i)).find()) return true;
                i = skipped;
                segmentStart = i;
                continue;
            }
            i++;
        }
        return JUEL_OPERATOR.matcher(text.substring(segmentStart)).find();
    }

    /** Text-based fallback for non-Groovy (e.g. JUEL) segments; also rewrites no-argument global variables. */
    private String rewritePayloadPaths(String text) {
        StringBuilder out = new StringBuilder();
        int i = 0;
        int literalStart = 0;
        while (i < text.length()) {
            int skipped = GroovyTokenScanner.skipLiteralOrComment(text, i);
            if (skipped != i) {
                out.append(rewriteCode(text.substring(literalStart, i))).append(text, i, skipped);
                i = skipped;
                literalStart = i;
                continue;
            }
            i++;
        }
        out.append(rewriteCode(text.substring(literalStart)));
        return out.toString();
    }

    private String rewriteCode(String code) {
        Matcher matcher = PAYLOAD_PATH.matcher(code);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            matcher.appendReplacement(out, Matcher.quoteReplacement(getVariableCall(matcher.group(1).substring(1))));
        }
        matcher.appendTail(out);
        return groovy.rewriteGlobalLiteralsInRawText(out.toString());
    }

    private static boolean isIdentifierChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '$';
    }

    private static boolean isSingleRead(String converted) {
        Optional<GroovySourceTree> tree = GroovySourceTree.parse(converted);
        if (tree.isEmpty()) return false;
        return tree.get().methodCalls().stream().anyMatch(call -> call.isImplicitThis()
                && (GET_VARIABLE.equals(call.getMethodAsString()) || GET_GLOBAL_VARIABLE.equals(call.getMethodAsString()))
                && tree.get().startOf(call) == 0 && tree.get().endOf(call) == converted.length());
    }
}
