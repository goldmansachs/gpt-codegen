package org.rj.modelgen.bpmn.script;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Positional text edits applied right-to-left, so everything outside the edited ranges is kept byte-for-byte.
 */
final class SourceEdits {

    private record Edit(int start, int end, String text, int tieBreak) {
        boolean isInsertion() {
            return start == end;
        }
    }

    private final List<Edit> edits = new ArrayList<>();

    void replace(int start, int end, String text) {
        edits.add(new Edit(start, end, text, 0));
    }

    /**
     * Inserts text at a position. When several insertions share a position, those with a lower {@code tieBreak}
     * end up further right; callers pass the start of the enclosing construct so outer closers follow inner ones.
     */
    void insert(int position, String text, int tieBreak) {
        edits.add(new Edit(position, position, text, tieBreak));
    }

    /** Empty if edits overlap or fall outside the source, i.e. they were computed from inconsistent spans. */
    Optional<String> apply(String source) {
        List<Edit> replacements = edits.stream().filter(e -> !e.isInsertion()).sorted(Comparator.comparingInt(Edit::start)).toList();
        for (int i = 1; i < replacements.size(); i++) {
            if (replacements.get(i).start() < replacements.get(i - 1).end()) return Optional.empty();
        }
        for (Edit edit : edits) {
            if (edit.start() < 0 || edit.end() > source.length() || edit.end() < edit.start()) return Optional.empty();
            if (edit.isInsertion() && replacements.stream().anyMatch(r -> r.start() < edit.start() && edit.start() < r.end())) {
                return Optional.empty();
            }
        }

        List<Edit> ordered = new ArrayList<>(edits);
        ordered.sort(Comparator.comparingInt(Edit::start).reversed()
                .thenComparing(Edit::isInsertion)
                .thenComparingInt(Edit::tieBreak));

        StringBuilder result = new StringBuilder(source);
        for (Edit edit : ordered) {
            result.replace(edit.start(), edit.end(), edit.text());
        }
        return Optional.of(result.toString());
    }
}
