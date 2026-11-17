package org.rj.modelgen.llm.util;

import org.apache.commons.lang3.StringUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

public final class ErrorMessages {
    private static final int MAX_CAUSES = 8;
    private static final int MAX_LENGTH = 1000;

    private ErrorMessages() {
    }

    // The exception's own message followed by those of its causes that add something, e.g. "DOM document is not valid: cvc-elt.4.2: ..."
    public static String describe(Throwable error) {
        if (error == null) return null;

        final List<String> parts = new ArrayList<>();
        final Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        Throwable current = error;
        while (current != null && seen.add(current) && seen.size() <= MAX_CAUSES) {
            final String message = StringUtils.normalizeSpace(current.getMessage());
            if (StringUtils.isNotBlank(message) && parts.stream().noneMatch(part -> part.contains(message))) {
                parts.add(message);
            }
            current = current.getCause();
        }

        final String description = parts.isEmpty() ? error.getClass().getSimpleName() : String.join(": ", parts);
        return StringUtils.abbreviate(description, MAX_LENGTH);
    }
}
