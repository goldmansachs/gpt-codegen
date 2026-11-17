package org.rj.modelgen.bpmn.script;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.rj.modelgen.bpmn.script.GroovyCanonicalConverter.*;
import static org.rj.modelgen.bpmn.script.GroovyTokenScanner.*;

/**
 * Lexical fallback for canonical text that doesn't parse as Groovy: finds canonical calls outside comments and string
 * literals, descending into GString interpolations.
 */
final class CanonicalCallScanner {

    private final GroovyCanonicalConverter converter;
    private final ReadResolver reads;

    CanonicalCallScanner(GroovyCanonicalConverter converter, ReadResolver reads) {
        this.converter = converter;
        this.reads = reads;
    }

    String convert(String text) {
        return rewrite(text, 0, text.length());
    }

    List<VariableReference> references(String text) {
        List<VariableReference> references = new ArrayList<>();
        scan(text, 0, text.length(), call -> addReference(call, references));
        return references;
    }

    List<VariableReference> literalReferences(String text) {
        List<VariableReference> references = new ArrayList<>();
        scanLiteral(text, call -> addReference(call, references));
        return references;
    }

    List<Map.Entry<String, Integer>> globalReferences(String text) {
        List<Map.Entry<String, Integer>> globals = new ArrayList<>();
        scan(text, 0, text.length(), call -> addGlobalReference(call, globals));
        return globals;
    }

    List<Map.Entry<String, Integer>> literalGlobalReferences(String text) {
        List<Map.Entry<String, Integer>> globals = new ArrayList<>();
        scanLiteral(text, call -> addGlobalReference(call, globals));
        return globals;
    }

    private static void addReference(Call call, List<VariableReference> references) {
        String path = normalizePath(call.firstArgumentValue());
        if (path == null) return;
        if (GET_VARIABLE.equals(call.name()) && call.arguments().size() <= 2) {
            references.add(VariableReference.read(path, call.arguments().size() == 2 ? call.argumentValue(1) : null));
        } else if (SET_VARIABLE.equals(call.name()) && call.arguments().size() >= 2) {
            String type = call.arguments().size() == 3 ? call.argumentValue(2) : null;
            references.add(VariableReference.write(path, type == null ? OBJECT : type));
        }
    }

    private static void addGlobalReference(Call call, List<Map.Entry<String, Integer>> globals) {
        if (!GET_GLOBAL_VARIABLE.equals(call.name()) || call.firstArgumentValue() == null) return;
        int count = 0;
        if (call.arguments().size() >= 2) {
            String list = call.argumentText(1).strip();
            count = list.startsWith("[") && list.endsWith("]")
                    ? (int) splitArguments(list, 1, list.length() - 1).stream().filter(p -> !list.substring(p[0], p[1]).isBlank()).count()
                    : -1;
        }
        globals.add(Map.entry(call.firstArgumentValue(), count));
    }

    /** Replacement for a read call starting at {@code i} in template literal text, with the index after it; or null. */
    Map.Entry<String, Integer> convertReadCallAt(String text, int i, int to) {
        Call call = callAt(text, i, to, true);
        if (call == null || SET_VARIABLE.equals(call.name())) return null;
        String replacement = convertCall(call);
        return replacement == null ? null : Map.entry(replacement, call.close() + 1);
    }

    private record Call(String name, String text, int start, int open, int close, List<int[]> arguments) {
        String argumentText(int index) {
            int[] part = arguments.get(index);
            return text.substring(part[0], part[1]);
        }

        String argumentValue(int index) {
            if (index >= arguments.size()) return null;
            String argument = argumentText(index).strip();
            String[] literal = simpleStringLiteral(argument, 0);
            return literal != null && Integer.parseInt(literal[1]) == argument.length() ? literal[0] : null;
        }

        String firstArgumentValue() {
            return arguments.isEmpty() ? null : argumentValue(0);
        }
    }

    private String rewrite(String text, int from, int to) {
        StringBuilder out = new StringBuilder();
        int i = from;
        while (i < to) {
            char c = text.charAt(i);
            if (c == '"') {
                i = copyGString(text, i, to, out);
                continue;
            }
            int skipped = skipLiteralOrComment(text, i);
            if (skipped != i) {
                out.append(text, i, Math.min(skipped, to));
                i = skipped;
                continue;
            }
            Call call = callAt(text, i, to);
            if (call != null) {
                String replacement = convertCall(call);
                if (replacement != null) {
                    out.append(replacement);
                    i = call.close() + 1;
                    continue;
                }
            }
            if (isIdentifierStart(c)) {
                int end = i;
                while (end < to && isIdentifierPart(text.charAt(end))) end++;
                out.append(text, i, end);
                i = end;
                continue;
            }
            out.append(c);
            i++;
        }
        return out.toString();
    }

    private int copyGString(String text, int start, int to, StringBuilder out) {
        String delimiter = text.startsWith("\"\"\"", start) ? "\"\"\"" : "\"";
        out.append(delimiter);
        int i = start + delimiter.length();
        while (i < to) {
            char c = text.charAt(i);
            if (c == '\\' && i + 1 < to) {
                out.append(text, i, i + 2);
                i += 2;
            } else if (text.startsWith(delimiter, i)) {
                out.append(delimiter);
                return i + delimiter.length();
            } else if (c == '$' && i + 1 < to && text.charAt(i + 1) == '{') {
                int close = matchingBracket(text, i + 1);
                if (close < 0 || close >= to) {
                    out.append(text, i, to);
                    return to;
                }
                out.append("${").append(rewrite(text, i + 2, close)).append('}');
                i = close + 1;
            } else {
                out.append(c);
                i++;
            }
        }
        return to;
    }

    private void scan(String text, int from, int to, Consumer<Call> consumer) {
        int i = from;
        while (i < to) {
            char c = text.charAt(i);
            if (c == '"') {
                String delimiter = text.startsWith("\"\"\"", i) ? "\"\"\"" : "\"";
                int j = i + delimiter.length();
                while (j < to && !text.startsWith(delimiter, j)) {
                    if (text.charAt(j) == '\\') {
                        j += 2;
                    } else if (text.charAt(j) == '$' && j + 1 < to && text.charAt(j + 1) == '{') {
                        int close = matchingBracket(text, j + 1);
                        if (close < 0) return;
                        scan(text, j + 2, close, consumer);
                        j = close + 1;
                    } else {
                        j++;
                    }
                }
                i = j + delimiter.length();
                continue;
            }
            int skipped = skipLiteralOrComment(text, i);
            if (skipped != i) {
                i = skipped;
                continue;
            }
            Call call = callAt(text, i, to);
            if (call != null) {
                consumer.accept(call);
                call.arguments().forEach(part -> scan(text, part[0], part[1], consumer));
                i = call.close() + 1;
                continue;
            }
            i++;
        }
    }

    private void scanLiteral(String text, Consumer<Call> consumer) {
        scanLiteral(text, 0, text.length(), consumer);
    }

    private void scanLiteral(String text, int from, int to, Consumer<Call> consumer) {
        int i = from;
        while (i < to) {
            Call call = callAt(text, i, to, true);
            if (call != null) {
                consumer.accept(call);
                call.arguments().forEach(part -> scanLiteral(text, part[0], part[1], consumer));
                i = call.close() + 1;
                continue;
            }
            i++;
        }
    }

    private static Call callAt(String text, int i, int to) {
        return callAt(text, i, to, false);
    }

    // Literal text has no identifiers or member access, so a call right after text ("REQ.getVariable('id')") counts.
    private static Call callAt(String text, int i, int to, boolean literalText) {
        if (!isIdentifierStart(text.charAt(i))) return null;
        if (!literalText && i > 0 && (isIdentifierPart(text.charAt(i - 1)) || text.charAt(i - 1) == '.')) return null;
        int end = i;
        while (end < to && isIdentifierPart(text.charAt(end))) end++;
        String name = text.substring(i, end);
        if (!GET_VARIABLE.equals(name) && !SET_VARIABLE.equals(name) && !GET_GLOBAL_VARIABLE.equals(name)) return null;
        int open = skipWhitespace(text, end);
        if (open >= to || text.charAt(open) != '(') return null;
        int close = matchingBracket(text, open);
        if (close < 0 || close >= to) return null;
        return new Call(name, text, i, open, close, splitArguments(text, open + 1, close));
    }

    private String convertCall(Call call) {
        String path = normalizePath(call.firstArgumentValue());
        int argumentCount = call.arguments().size();
        return switch (call.name()) {
            case GET_VARIABLE -> path != null && argumentCount <= 2 ? reads.resolve(path) : null;
            case SET_VARIABLE -> {
                if (path == null || argumentCount < 2 || argumentCount > 3) yield null;
                int[] value = call.arguments().get(1);
                // No statement context here, so always wrap: a parenthesized assignment also works as a value.
                yield "(" + PAYLOAD + "." + path + " =" + rewrite(call.text(), value[0], value[1]) + ")";
            }
            case GET_GLOBAL_VARIABLE -> {
                String name = call.firstArgumentValue();
                if (name == null) yield null;
                List<String> args = new ArrayList<>();
                if (argumentCount >= 2) {
                    String list = call.argumentText(1).strip();
                    if (!list.startsWith("[") || !list.endsWith("]")) yield null;
                    for (int[] part : splitArguments(list, 1, list.length() - 1)) {
                        String element = list.substring(part[0], part[1]).strip();
                        if (!element.isEmpty()) args.add(rewrite(element, 0, element.length()));
                    }
                }
                yield converter.resolveGlobal(name, args);
            }
            default -> null;
        };
    }
}
