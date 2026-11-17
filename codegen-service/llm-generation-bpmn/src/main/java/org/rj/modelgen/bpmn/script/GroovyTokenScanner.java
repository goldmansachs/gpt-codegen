package org.rj.modelgen.bpmn.script;

import java.util.ArrayList;
import java.util.List;

/**
 * Minimal lexical helpers for text that may not parse as Groovy: skips string literals (including GStrings with
 * nested interpolation) and comments, and matches balanced brackets.
 */
final class GroovyTokenScanner {

    private GroovyTokenScanner() {
    }

    /** Returns the index just past the literal or comment starting at {@code i}, or {@code i} if none starts there. */
    static int skipLiteralOrComment(String text, int i) {
        if (text.startsWith("//", i)) {
            int newline = text.indexOf('\n', i);
            return newline < 0 ? text.length() : newline + 1;
        }
        if (text.startsWith("/*", i)) {
            int close = text.indexOf("*/", i + 2);
            return close < 0 ? text.length() : close + 2;
        }
        if (text.startsWith("\"\"\"", i) || text.startsWith("'''", i)) {
            return skipString(text, i + 3, text.substring(i, i + 3));
        }
        char c = text.charAt(i);
        if (c == '"' || c == '\'') {
            return skipString(text, i + 1, String.valueOf(c));
        }
        if (text.startsWith("$/", i)) {
            int close = text.indexOf("/$", i + 2);
            if (close >= 0) return close + 2;
        }
        if (c == '/' && looksLikeRegexStart(text, i)) {
            int close = skipSlashyRegex(text, i + 1);
            if (close >= 0) return close;
        }
        return i;
    }

    /**
     * A bare {@code /} starts a slashy regex unless the previous significant character can end a value. Without
     * grammar context, a regex right after a keyword (e.g. {@code return /x/}) is missed.
     */
    private static boolean looksLikeRegexStart(String text, int slash) {
        int j = slash - 1;
        while (j >= 0 && Character.isWhitespace(text.charAt(j))) j--;
        if (j < 0) return true;
        char prev = text.charAt(j);
        return !(isIdentifierPart(prev) || prev == ')' || prev == ']' || prev == '}');
    }

    /** End index of a slashy regex body (just past its closing {@code /}), or -1 if none closes on this line. */
    private static int skipSlashyRegex(String text, int i) {
        while (i < text.length()) {
            char c = text.charAt(i);
            if (c == '\n') return -1;
            if (c == '\\') {
                i += 2;
            } else if (c == '/') {
                return i + 1;
            } else {
                i++;
            }
        }
        return -1;
    }

    private static int skipString(String text, int i, String delimiter) {
        boolean interpolating = delimiter.charAt(0) == '"';
        while (i < text.length()) {
            char c = text.charAt(i);
            if (c == '\\') {
                i += 2;
            } else if (text.startsWith(delimiter, i)) {
                return i + delimiter.length();
            } else if (interpolating && c == '$' && i + 1 < text.length() && text.charAt(i + 1) == '{') {
                int close = matchingBracket(text, i + 1);
                i = close < 0 ? text.length() : close + 1;
            } else {
                i++;
            }
        }
        return text.length();
    }

    static int matchingBracket(String text, int open) {
        char opening = text.charAt(open);
        char closing = switch (opening) {
            case '(' -> ')';
            case '[' -> ']';
            case '{' -> '}';
            default -> throw new IllegalArgumentException("Not a bracket: " + opening);
        };
        int depth = 0;
        int i = open;
        while (i < text.length()) {
            int skipped = skipLiteralOrComment(text, i);
            if (skipped != i) {
                i = skipped;
                continue;
            }
            char c = text.charAt(i);
            if (c == opening) depth++;
            else if (c == closing && --depth == 0) return i;
            i++;
        }
        return -1;
    }

    /** Splits the text between brackets on top-level commas; each part keeps its surrounding whitespace. */
    static List<int[]> splitArguments(String text, int from, int to) {
        List<int[]> parts = new ArrayList<>();
        int depth = 0;
        int partStart = from;
        int i = from;
        while (i < to) {
            int skipped = skipLiteralOrComment(text, i);
            if (skipped != i) {
                i = skipped;
                continue;
            }
            char c = text.charAt(i);
            if (c == '(' || c == '[' || c == '{') depth++;
            else if (c == ')' || c == ']' || c == '}') depth--;
            else if (c == ',' && depth == 0) {
                parts.add(new int[]{partStart, i});
                partStart = i + 1;
            }
            i++;
        }
        // A blank span with no commas (e.g. "f( )") means zero arguments, not one empty argument.
        if (!parts.isEmpty() || !text.substring(partStart, to).isBlank()) parts.add(new int[]{partStart, to});
        return parts;
    }

    static boolean isIdentifierStart(char c) {
        return Character.isLetter(c) || c == '_' || c == '$';
    }

    static boolean isIdentifierPart(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '$';
    }

    /** Parses a quoted string literal without escapes or interpolation at {@code i}; returns {value, endIndex} or null. */
    static String[] simpleStringLiteral(String text, int i) {
        if (i >= text.length()) return null;
        char quote = text.charAt(i);
        if (quote != '\'' && quote != '"') return null;
        int close = text.indexOf(quote, i + 1);
        if (close < 0) return null;
        String value = text.substring(i + 1, close);
        if (value.contains("\\") || (quote == '"' && value.contains("$")) || value.contains("\n")) return null;
        return new String[]{value, String.valueOf(close + 1)};
    }

    static int skipWhitespace(String text, int i) {
        while (i < text.length() && Character.isWhitespace(text.charAt(i))) i++;
        return i;
    }
}
