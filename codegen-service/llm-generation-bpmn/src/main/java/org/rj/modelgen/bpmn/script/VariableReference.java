package org.rj.modelgen.bpmn.script;

/**
 * A {@code getVariable}/{@code setVariable} call in canonical script syntax.
 *
 * @param path         variable path, e.g. {@code a.b} or {@code cd[-1].status}
 * @param type         declared type for writes; null for reads
 * @param sourceNodeId optional id of the node that set the value, given as the second {@code getVariable} argument
 */
public record VariableReference(String path, String type, String sourceNodeId) {

    public static VariableReference read(String path, String sourceNodeId) {
        return new VariableReference(path, null, sourceNodeId);
    }

    public static VariableReference write(String path, String type) {
        return new VariableReference(path, type, null);
    }

    public String root() {
        return PayloadPath.root(path);
    }
}
