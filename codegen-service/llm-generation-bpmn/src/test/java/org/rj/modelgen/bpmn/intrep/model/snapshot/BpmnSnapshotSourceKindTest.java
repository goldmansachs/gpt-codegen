package org.rj.modelgen.bpmn.intrep.model.snapshot;

import org.junit.jupiter.api.Test;
import org.rj.modelgen.bpmn.intrep.model.ElementNodeInput;
import org.rj.modelgen.llm.util.Util;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class BpmnSnapshotSourceKindTest {
    @Test
    void sameTextWithADifferentSourceKindIsAnIntentionalChange() {
        var expression = ElementNodeInput.createExpression("assignee", "userId");
        String key = InputKeys.keysFor(List.of(expression), InputKeys.ROOT, null).get(0);
        var snapshot = new NodeSnapshot();
        snapshot.setInputs(List.of(new InputValue(key, "userId", "${userId}", "EXPRESSION")));
        assertTrue(snapshot.matchesInputs(List.of(expression), null));
        assertFalse(snapshot.matchesInputs(List.of(ElementNodeInput.createConstant("assignee", "userId")), null));
        assertTrue(snapshot.findInput(key, "userId", "EXPRESSION").isPresent());
        assertTrue(snapshot.findInput(key, "userId", "CONSTANT").isEmpty());
        assertTrue(snapshot.matchesInputs(List.of(ElementNodeInput.createExpression("assignee", "${userId}")), null));
    }

    @Test
    void reorderedFallbackDoesNotMatchAnEntryOfTheWrongSourceKind() {
        var snapshot = new NodeSnapshot();
        snapshot.setInputs(List.of(new InputValue("root.items[0].value", "same", "${same}", "EXPRESSION"),
                new InputValue("root.items[1].value", "same", "same", "CONSTANT")));
        assertEquals("same", snapshot.findInput("root.items[2].value", "same", "CONSTANT").orElseThrow().getRaw());
        assertEquals("${same}", snapshot.findInput("root.items[2].value", "same", "EXPRESSION").orElseThrow().getRaw());
    }

    @Test
    void serializedSourceKindsRoundTripAndOlderSnapshotsKeepTheirFallback() {
        var input = new InputValue("input", "same", "${same}", "EXPRESSION");
        var restored = Util.deserializeOrThrow(Util.serializeOrThrow(input), InputValue.class);
        assertEquals("EXPRESSION", restored.getVariableSource());
        assertFalse(restored.matchesVariableSource("CONSTANT"));
        var legacy = Util.deserializeOrThrow("{\"key\":\"input\",\"canonical\":\"same\",\"raw\":\"${same}\"}", InputValue.class);
        assertTrue(legacy.matchesVariableSource("EXPRESSION"));
        assertTrue(legacy.matchesVariableSource("CONSTANT"));
    }
}
