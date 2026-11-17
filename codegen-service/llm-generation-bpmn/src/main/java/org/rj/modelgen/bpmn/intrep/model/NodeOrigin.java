package org.rj.modelgen.bpmn.intrep.model;

public enum NodeOrigin {
    EXISTING,
    GENERATED;

    /** An unset origin is treated as not generated, the safe default for leaving existing content untouched. */
    public static boolean isGenerated(NodeOrigin origin) {
        return origin == GENERATED;
    }
}
