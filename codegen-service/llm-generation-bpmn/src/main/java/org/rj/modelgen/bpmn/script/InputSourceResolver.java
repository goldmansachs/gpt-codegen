package org.rj.modelgen.bpmn.script;

import org.rj.modelgen.bpmn.component.BpmnComponent;
import org.rj.modelgen.bpmn.component.common.BpmnComponentInputSourceType;

import java.util.List;
import java.util.Set;

import static org.rj.modelgen.bpmn.component.common.BpmnComponentInputSourceType.*;

/**
 * Decides how a value read from BPMN is interpreted, from the input's definition rather than its content: a one-line
 * script is still a script, and literal text containing {@code payload.} is still a constant.
 */
public final class InputSourceResolver {

    private static final Set<String> CONDITION_INPUTS = Set.of("conditionExpression", "completionCondition");

    private InputSourceResolver() {
    }

    public static BpmnComponentInputSourceType resolve(BpmnComponent.InputVariable definition, String inputName, String rawValue) {
        List<BpmnComponentInputSourceType> allowed = definition == null ? null : definition.getAllowedInputSourceTypes();
        boolean declared = allowed != null && !allowed.isEmpty();

        if (isScriptInput(inputName) || (declared && allowed.size() == 1 && allowed.get(0) == SCRIPT)) {
            return SCRIPT;
        }
        // Classified by content even when the schema allows only EXPRESSION: that constrains validation, not what the current value is.
        boolean expressionAllowed = !declared || allowed.contains(EXPRESSION);
        if (expressionAllowed && (isConditionInput(inputName) || (rawValue != null && rawValue.contains("${")))) {
            return EXPRESSION;
        }
        return CONSTANT;
    }

    public static boolean isScriptInput(String inputName) {
        return inputName != null && (inputName.equals("script") || inputName.endsWith("Script"));
    }

    public static boolean isConditionInput(String inputName) {
        return inputName != null && CONDITION_INPUTS.contains(inputName);
    }
}
