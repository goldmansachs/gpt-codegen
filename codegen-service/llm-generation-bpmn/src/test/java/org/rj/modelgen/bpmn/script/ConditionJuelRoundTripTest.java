package org.rj.modelgen.bpmn.script;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class ConditionJuelRoundTripTest {

    private final ExpressionTemplateConverter converter = new ExpressionTemplateConverter(new GroovyCanonicalConverter(null));

    private static final List<String> CONDITIONS = List.of(
            "${not empty payload.items}",
            "${empty payload.items}",
            "${!empty payload.items}",
            "${not payload.flag}",
            "${payload.a eq 1 and payload.b ne 2}",
            "${not empty payload.items and payload.total gt 3}",
            "${payload.status eq 'x' or not empty payload.owner}");

    @Test
    void aJuelConditionRoundTripsToTheSameExpression() {
        for (String condition : CONDITIONS) {
            String canonical = converter.conditionToCanonical(condition);
            assertEquals(condition, converter.conditionToPayload(canonical, ReadResolver.PAYLOAD), "round trip of " + condition + " via " + canonical);
        }
    }

    @Test
    void noCanonicalCallSurvivesInTheRenderedCondition() {
        for (String condition : CONDITIONS) {
            String rendered = converter.conditionToPayload(converter.conditionToCanonical(condition), ReadResolver.PAYLOAD);
            assertFalse(rendered.contains("getVariable"), "canonical call leaked from " + condition + ": " + rendered);
        }
    }

    @Test
    void aBracedJuelSegmentInCanonicalFormIsConvertedToo() {
        assertEquals("${not empty payload.items}", converter.conditionToPayload("${not empty getVariable('items')}", ReadResolver.PAYLOAD));
    }
}
