package org.rj.modelgen.bpmn.script;

import java.util.regex.Pattern;

/**
 * Variable paths shared by {@code getVariable} and {@code setVariable}: {@code name ( '.' name | '[' index ']' )*},
 * where an index is an integer literal or a local identifier.
 */
public final class PayloadPath {

    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_$][A-Za-z0-9_$]*");
    private static final Pattern PATH = Pattern.compile(
            "[A-Za-z_$][A-Za-z0-9_$]*(?:\\.[A-Za-z_$][A-Za-z0-9_$]*|\\[(?:-?\\d+|[A-Za-z_$][A-Za-z0-9_$]*)])*");

    private PayloadPath() {
    }

    public static boolean isValid(String path) {
        return path != null && PATH.matcher(path).matches();
    }

    static boolean isIdentifier(String name) {
        return name != null && IDENTIFIER.matcher(name).matches();
    }

    public static String root(String path) {
        if (path == null) return null;
        int end = path.length();
        int dot = path.indexOf('.');
        int bracket = path.indexOf('[');
        if (dot >= 0) end = dot;
        if (bracket >= 0 && bracket < end) end = bracket;
        return path.substring(0, end);
    }

    /** True if {@code path} is {@code prefix} or a sub-path of it. */
    public static boolean isWithin(String path, String prefix) {
        if (path == null || prefix == null || !path.startsWith(prefix)) return false;
        if (path.length() == prefix.length()) return true;
        char next = path.charAt(prefix.length());
        return next == '.' || next == '[';
    }
}
