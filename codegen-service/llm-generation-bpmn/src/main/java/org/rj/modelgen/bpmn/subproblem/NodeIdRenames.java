package org.rj.modelgen.bpmn.subproblem;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

/** The new ids that elements of one subprocess were given because another level of the merged model already used their id, by old id. */
final class NodeIdRenames {

    static final NodeIdRenames NONE = new NodeIdRenames();

    private final Map<String, String> newIdsByOldId = new HashMap<>();

    void add(String id, String newId) {
        newIdsByOldId.put(id, newId);
    }

    boolean isEmpty() {
        return newIdsByOldId.isEmpty();
    }

    boolean isRenamed(String id) {
        return newIdsByOldId.containsKey(id);
    }

    boolean isNewId(String id) {
        return newIdsByOldId.containsValue(id);
    }

    Collection<String> newIds() {
        return newIdsByOldId.values();
    }

    /** The new id of the element, or its own id when it kept it. */
    String newId(String id) {
        return newIdsByOldId.getOrDefault(id, id);
    }
}
