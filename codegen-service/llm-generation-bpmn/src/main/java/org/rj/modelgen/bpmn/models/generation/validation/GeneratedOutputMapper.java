package org.rj.modelgen.bpmn.models.generation.validation;

import org.rj.modelgen.bpmn.component.BpmnComponentLibrary;
import org.rj.modelgen.bpmn.component.globalvars.library.BpmnGlobalVariableLibrary;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.bpmn.intrep.model.ElementNode;
import org.rj.modelgen.bpmn.intrep.model.ElementNodeInput;
import org.rj.modelgen.bpmn.script.GroovyCanonicalConverter;
import org.rj.modelgen.bpmn.script.ExpressionTemplateConverter;
import org.rj.modelgen.bpmn.script.InputSourceResolver;

import java.util.Map;

import static org.rj.modelgen.bpmn.component.common.BpmnComponentInputSourceType.EXPRESSION;
import static org.rj.modelgen.bpmn.component.common.BpmnComponentInputSourceType.SCRIPT;

/** Reverse-render step showing generated node outputs to the LLM by name, but only where reading them is valid. */
public final class GeneratedOutputMapper {

    private GeneratedOutputMapper() {
    }

    public static void apply(BpmnIntermediateModel model, BpmnComponentLibrary componentLibrary, BpmnGlobalVariableLibrary globalVariableLibrary) {
        GeneratedOutputScope scope = GeneratedOutputScope.of(model, componentLibrary);
        GroovyCanonicalConverter converter = new GroovyCanonicalConverter(globalVariableLibrary);
        model.getAllNodesRecursive().forEach(node -> {
            if (node.getInputs() == null) return;
            for (ElementNodeInput input : node.getInputs()) {
                map(node, input, input.getName(), scope, converter);
            }
        });
    }

    private static void map(ElementNode node, ElementNodeInput input, String topLevelInput, GeneratedOutputScope scope, GroovyCanonicalConverter converter) {
        if (input.hasProperties()) {
            input.getProperties().forEach(property -> map(node, property, topLevelInput, scope, converter));
            return;
        }
        if (input.getValue() == null || input.isRawPassthrough()) return;
        Map<String, String> outputs = scope.mappableTo(node.getId(), topLevelInput);
        if (outputs.isEmpty()) return;

        boolean wholeExpression = EXPRESSION.toString().equals(input.getVariableSource())
                && (InputSourceResolver.isConditionInput(input.getName()) || node.rendersBareExpression(input.getName()));
        if (SCRIPT.toString().equals(input.getVariableSource()) || wholeExpression) {
            converter.mapGeneratedOutputs(input.getValue(), outputs).ifPresent(input::setValue);
        } else if (EXPRESSION.toString().equals(input.getVariableSource())) {
            input.setValue(ExpressionTemplateConverter.mapSegments(input.getValue(), inner -> converter.mapGeneratedOutputs(inner, outputs).orElse(inner)));
        }
    }
}
