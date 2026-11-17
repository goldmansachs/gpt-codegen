package org.rj.modelgen.bpmn.script;

import org.junit.jupiter.api.Test;
import org.rj.modelgen.bpmn.component.BpmnComponent;
import org.rj.modelgen.bpmn.component.common.BpmnComponentInputSourceType;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InputSourceResolverTest {

    private static BpmnComponent.InputVariable expressionOnly() {
        BpmnComponent.InputVariable definition = new BpmnComponent.InputVariable("parameterExpression", "desc");
        definition.setAllowedInputSourceTypes(List.of(BpmnComponentInputSourceType.EXPRESSION));
        return definition;
    }

    @Test
    void aLiteralStaysConstantEvenWhenOnlyExpressionIsAllowed() {
        assertEquals(BpmnComponentInputSourceType.CONSTANT, InputSourceResolver.resolve(expressionOnly(), "parameterExpression", "jdoe, asmith"));
    }

    @Test
    void aTemplatedLiteralStillClassifiesAsExpression() {
        assertEquals(BpmnComponentInputSourceType.EXPRESSION, InputSourceResolver.resolve(expressionOnly(), "parameterExpression", "${payload.x}"));
    }

}
