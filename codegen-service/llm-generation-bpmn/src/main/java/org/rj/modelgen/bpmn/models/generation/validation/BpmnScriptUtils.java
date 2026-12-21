package org.rj.modelgen.bpmn.models.generation.validation;

import org.rj.modelgen.bpmn.component.BpmnComponent;
import org.rj.modelgen.bpmn.component.BpmnComponentLibrary;
import org.rj.modelgen.bpmn.component.common.BpmnComponentInputSourceType;
import org.rj.modelgen.bpmn.component.globalvars.library.BpmnGlobalVariableLibrary;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.bpmn.intrep.model.ElementNodeInput;
import org.rj.modelgen.bpmn.intrep.model.assets.BpmnModelAssets;
import org.rj.modelgen.bpmn.script.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;
import java.util.regex.Pattern;

public class BpmnScriptUtils {

    private static final Logger LOG = Logger.getLogger(BpmnScriptUtils.class.getName());
    private static final GroovyCanonicalConverter REFERENCE_READER = new GroovyCanonicalConverter(null);
    private static final String CANONICAL_THROW = "throw";

    public static List<VariableReference> retrieveReadReferences(String inputValue) {
        return REFERENCE_READER.readReferences(inputValue);
    }

    public static List<VariableReference> retrieveLiteralReferences(String inputValue) {
        return REFERENCE_READER.literalReferences(inputValue);
    }

    public static List<Map.Entry<String, Integer>> retrieveLiteralGlobalVariableCalls(String inputValue) {
        return REFERENCE_READER.literalGlobalVariableReferences(inputValue);
    }

    public static Set<String> retrieveRootsWrittenInPlace(String inputValue) {
        return REFERENCE_READER.rootsWrittenInPlace(inputValue);
    }

    public static List<PayloadVariable> retrieveWriteVariables(String inputValue) {
        List<PayloadVariable> variables = new ArrayList<>();
        for (VariableReference reference : REFERENCE_READER.writeReferences(inputValue)) {
            variables.add(new PayloadVariable(reference.path(), reference.type().toLowerCase()));
        }
        return variables;
    }

    /** Payload variables written by the SCRIPT inputs of every node of the model, including its sub-models. */
    public static Set<PayloadVariable> retrieveWrittenVariables(BpmnIntermediateModel model) {
        final Set<PayloadVariable> written = new HashSet<>();
        model.getAllNodesRecursive().forEach(node -> {
            if (node.getInputs() != null) node.getInputs().forEach(input -> collectWrittenVariables(input, written));
        });
        return written;
    }

    private static void collectWrittenVariables(ElementNodeInput input, Set<PayloadVariable> written) {
        if (input.hasProperties()) {
            input.getProperties().forEach(property -> collectWrittenVariables(property, written));
        } else if (BpmnComponentInputSourceType.SCRIPT.toString().equals(input.getVariableSource())) {
            written.addAll(retrieveWriteVariables(input.getValue()));
        }
    }

    /** Global variable names with the number of arguments passed (-1 if the arguments are not a list literal). */
    public static List<Map.Entry<String, Integer>> retrieveGlobalVariableCalls(String inputValue) {
        return REFERENCE_READER.globalVariableReferences(inputValue);
    }

    public static String resolveVariableReadsAsPayloadVar(String inputValue, boolean withInterpolation) {
        if (inputValue == null) return null;
        var groovy = new GroovyCanonicalConverter(null);
        return withInterpolation
                ? new ExpressionTemplateConverter(groovy).toPayload(inputValue, ReadResolver.PAYLOAD)
                : groovy.toPayload(inputValue, ReadResolver.PAYLOAD);
    }

    public static String resolveVariableReads(String inputValue, BpmnComponentLibrary componentLibrary, boolean withInterpolation) {
        if (inputValue == null) return null;
        var groovy = new GroovyCanonicalConverter(null);
        ReadResolver reads = generatedOutputResolver(componentLibrary);
        return withInterpolation
                ? new ExpressionTemplateConverter(groovy).toPayload(inputValue, reads)
                : groovy.toPayload(inputValue, reads);
    }

    /** Maps a read to the first component output with that name (e.g. {@code reasonCode}), otherwise to the payload. */
    public static ReadResolver generatedOutputResolver(BpmnComponentLibrary componentLibrary) {
        return path -> {
            if (componentLibrary != null) {
                String root = PayloadPath.root(path);
                List<Map.Entry<BpmnComponent, BpmnComponent.Variable>> matchingOutputs = componentLibrary.getComponents().stream()
                        .filter(component -> component.getGeneratedOutputs() != null)
                        .flatMap(component -> component.getGeneratedOutputs().stream()
                                .filter(output -> output.getName().equals(root) && output.getResolveValue() != null)
                                .map(output -> Map.entry(component, output)))
                        .toList();
                if (!matchingOutputs.isEmpty()) {
                    if (matchingOutputs.stream().map(match -> match.getValue().getResolveValue()).distinct().count() > 1) {
                        LOG.warning(String.format("Variable '%s' is a generated output of multiple components. Using the first match for resolution.", root));
                    }
                    final var first = matchingOutputs.get(0);
                    return GeneratedOutputScope.resolveForProducer(first.getValue().getResolveValue(), null, first.getKey()) + path.substring(root.length());
                }
            }
            return ReadResolver.PAYLOAD.resolve(path);
        };
    }

    public static String resolveScript(String canonical, BpmnGlobalVariableLibrary globalVariableLibrary, ReadResolver reads, String errorThrowCall) {
        if (canonical == null || canonical.isEmpty()) return canonical;
        String resolved = new GroovyCanonicalConverter(globalVariableLibrary).toPayload(canonical, reads);
        return errorThrowCall == null ? resolved : ScriptCalls.replaceCall(resolved, CANONICAL_THROW, errorThrowCall);
    }

    public static String resolveExpression(String canonical, String inputName, BpmnGlobalVariableLibrary globalVariableLibrary, ReadResolver reads) {
        if (canonical == null || canonical.isEmpty()) return canonical;
        var groovy = new GroovyCanonicalConverter(globalVariableLibrary);
        if (InputSourceResolver.isConditionInput(inputName)) {
            return new ExpressionTemplateConverter(groovy).conditionToPayload(canonical, reads);
        }
        return new ExpressionTemplateConverter(groovy).toPayload(canonical, reads);
    }

    public static String resolveBareExpression(String canonical, BpmnGlobalVariableLibrary globalVariableLibrary, ReadResolver reads) {
        return new ExpressionTemplateConverter(new GroovyCanonicalConverter(globalVariableLibrary)).bareToPayload(canonical, reads);
    }

    // In the replacement template $1 is the message, which defaults to "" for a messageless throw().
    public static String resolveErrorThrows(String inputValue, String replacement) {
        return ScriptCalls.replaceCallWithTemplate(inputValue, CANONICAL_THROW, replacement, "\"\"");
    }

    public static String stripInterpolationSyntax(String expression) {
        if (expression.startsWith("${") && expression.endsWith("}")) {
            return expression.substring(2, expression.length() - 1); // Remove ${ and }
        }
        return expression;
    }

    public static String stripQuotes(String expression) {
        expression = expression.strip();
        // length() > 1 so a single quote character isn't treated as both its own opening and closing quote
        boolean quoted = expression.length() > 1
                && ((expression.startsWith("\"") && expression.endsWith("\"")) || (expression.startsWith("'") && expression.endsWith("'")));
        if (quoted) {
            return expression.substring(1, expression.length() - 1);
        }
        return expression;
    }

    // Whether a reverse-rendered value is treated as a script, expression template, or constant comes from the
    // input's definition, not its content; the source value is kept so an unedited value renders exactly as it was.
    public static void formatInputValue(ElementNodeInput input, BpmnComponent.InputVariable definition, BpmnComponentLibrary componentLibrary, BpmnGlobalVariableLibrary globalVariableLibrary) {
        formatInputValue(input, definition, false, componentLibrary, globalVariableLibrary);
    }

    // A bare expression is always an expression, so it is not classified by looking for ${...} in its content.
    public static void formatInputValue(ElementNodeInput input, BpmnComponent.InputVariable definition, boolean bareExpression, BpmnComponentLibrary componentLibrary, BpmnGlobalVariableLibrary globalVariableLibrary) {
        String rawValue = input.getValue();
        BpmnComponentInputSourceType source = bareExpression ? BpmnComponentInputSourceType.EXPRESSION : InputSourceResolver.resolve(definition, input.getName(), rawValue);
        input.setVariableSource(source.toString());
        if (rawValue == null || rawValue.isEmpty()) return;

        input.setRawValue(rawValue);
        var groovy = new GroovyCanonicalConverter(globalVariableLibrary);
        String canonical = switch (source) {
            case SCRIPT -> groovy.toCanonical(rawValue)
                    .map(script -> ScriptCalls.replaceCall(script, errorThrowCall(componentLibrary), CANONICAL_THROW))
                    .orElseGet(() -> {
                        input.setRawPassthrough(true);
                        return rawValue;
                    });
            case EXPRESSION -> expressionToCanonical(new ExpressionTemplateConverter(groovy), input.getName(), rawValue, bareExpression);
            case CONSTANT -> rawValue;
        };
        input.setValue(canonical);
    }

    public static void formatInputValue(ElementNodeInput input, BpmnComponentLibrary componentLibrary, BpmnGlobalVariableLibrary globalVariableLibrary) {
        formatInputValue(input, null, componentLibrary, globalVariableLibrary);
    }

    private static String expressionToCanonical(ExpressionTemplateConverter converter, String inputName, String rawValue, boolean bareExpression) {
        if (bareExpression) return converter.bareToCanonical(rawValue);
        return InputSourceResolver.isConditionInput(inputName) ? converter.conditionToCanonical(rawValue) : converter.toCanonical(rawValue);
    }

    public static void formatInputs(List<ElementNodeInput> inputs, List<BpmnComponent.InputVariable> definitions, BpmnComponentLibrary componentLibrary, BpmnGlobalVariableLibrary globalVariableLibrary) {
        if (inputs == null) return;
        for (ElementNodeInput input : inputs) {
            BpmnComponent.InputVariable definition = definitions == null ? null : definitions.stream()
                    .filter(d -> d.getName().equals(input.getName()))
                    .findFirst()
                    .orElse(null);
            if (input.hasProperties()) {
                formatInputs(input.getProperties(), definition == null ? null : definition.getProperties(), componentLibrary, globalVariableLibrary);
            } else {
                formatInputValue(input, definition, componentLibrary, globalVariableLibrary);
            }
        }
    }

    private static String errorThrowCall(BpmnComponentLibrary componentLibrary) {
        return componentLibrary == null ? "throw new Exception" : componentLibrary.getErrorThrowCall();
    }

    /**
     * Post-processes all inputs after reverse rendering to set isProvided based on unresolved input keys.
     * Default is true (provided/resolved). Inputs whose keys appear in unresolvedInputKeys are set to false.
     * Handles nested properties and repeating inputs with stable ID disambiguation.
     */
    public static void applyIsProvidedToAllInputs(String nodeId, List<ElementNodeInput> inputs, BpmnModelAssets modelAssets, BpmnComponent elementDefinition, String idPropertyName) {
        if (inputs == null) return;
        Set<String> unresolvedInputKeys = modelAssets != null ? modelAssets.collectUnresolvedInputKeys(nodeId) : Set.of();

        if (unresolvedInputKeys == null || unresolvedInputKeys.isEmpty()) {
            return;
        }

        Map<String, Integer> occurrences = new HashMap<>();
        for (ElementNodeInput input : inputs) {
            applyIsProvidedRecursive(input, "", unresolvedInputKeys, elementDefinition, idPropertyName, occurrences);
        }
    }

    private static void applyIsProvidedRecursive(ElementNodeInput input, String parentKey, Set<String> unresolvedInputKeys, BpmnComponent component, String idPropertyName, Map<String, Integer> occurrences) {
        String segment = buildInputKeySegment(input, component, idPropertyName, occurrences);

        if (input.hasProperties()) {
            String inputKey = buildFullInputKey(parentKey, segment);

            Map<String, Integer> propertyOccurrences = new HashMap<>();
            for (ElementNodeInput prop : input.getProperties()) {
                if (idPropertyName != null && idPropertyName.equals(prop.getName())) {
                    prop.setIsProvided(true);
                    continue;
                }
                applyIsProvidedRecursive(prop, inputKey, unresolvedInputKeys, component, idPropertyName, propertyOccurrences);
            }
        } else {
            String inputKey = buildFullInputKey(parentKey, segment);
            input.setIsProvided(!unresolvedInputKeys.contains(inputKey));
        }
    }

    // occurrences disambiguates repeating array entries with no stable id (mirrors InputKeys.keysFor).
    public static String buildInputKeySegment(ElementNodeInput input, BpmnComponent component, String idPropertyName, Map<String, Integer> occurrences) {
        String alias = resolveInputAlias(input.getName(), component);

        if (input.hasProperties() && idPropertyName != null) {
            String stableId = input.findPropertyValueOrDefault(idPropertyName, null);
            if (stableId != null) {
                return alias + "[" + stableId + "]";
            }
        }
        int occurrence = occurrences.merge(alias, 1, Integer::sum);
        return occurrence == 1 ? alias : alias + "#" + occurrence;
    }

    private static String buildFullInputKey(String parentKey, String segment) {
        return parentKey.isEmpty() ? segment : parentKey + "." + segment;
    }


    public static String resolveInputAlias(String inputName, BpmnComponent component) {
        if (component == null || inputName == null) return inputName;
        return component.getInputVariable(inputName)
                .map(iv -> iv.getAlias() != null ? iv.getAlias() : iv.getName())
                .orElse(inputName);
    }

    // --- Groovy string escaping (for embedding untrusted content in generated Groovy scripts) ---

    private static final Pattern SAFE_INTERPOLATION_EXPRESSION =
            Pattern.compile("^[A-Za-z_][A-Za-z0-9_]*(?:\\.[A-Za-z_][A-Za-z0-9_]*)*$");

    // Fully escapes a value for embedding as an inert Groovy string literal - use for any value
    // that must never execute code. Escapes every quote individually (not just runs of 3) so a
    // value ending in 1-2 raw quotes can't combine with the """ appended right after to form an
    // unintended closing run.
    public static String escapeGroovy(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("$", "\\$");
    }

    // Escapes a value for embedding in a Groovy GString, leaving ${...} live only when its content
    // is a safe dotted identifier path - lets caller-supplied text reference payload/response data
    // without allowing arbitrary Groovy expressions to execute.
    public static String escapeGroovyWithSafeInterpolation(String s) {
        String escaped = escapeGroovy(s);
        StringBuilder result = new StringBuilder(escaped.length());
        int i = 0;
        while (i < escaped.length()) {
            if (escaped.charAt(i) == '\\' && i + 2 < escaped.length()
                    && escaped.charAt(i + 1) == '$' && escaped.charAt(i + 2) == '{') {
                int closeBrace = findUnnestedClosingBrace(escaped, i + 3);
                if (closeBrace != -1) {
                    String expr = escaped.substring(i + 3, closeBrace);
                    if (SAFE_INTERPOLATION_EXPRESSION.matcher(expr.trim()).matches()) {
                        result.append("${").append(expr).append("}");
                    } else {
                        result.append(escaped, i, closeBrace + 1);
                    }
                    i = closeBrace + 1;
                    continue;
                }
            }
            result.append(escaped.charAt(i));
            i++;
        }
        return result.toString();
    }

    // Escapes a value for embedding in a Groovy GString, leaving ANY ${...} placeholder live - only
    // for fields explicitly marked "Accepts Expression" in the UI.
    public static String escapeGroovyAsExpression(String s) {
        String escaped = escapeGroovy(s);
        StringBuilder result = new StringBuilder(escaped.length());
        int i = 0;
        while (i < escaped.length()) {
            if (escaped.charAt(i) == '\\' && i + 2 < escaped.length()
                    && escaped.charAt(i + 1) == '$' && escaped.charAt(i + 2) == '{') {
                result.append('$');
                i += 2;
            } else {
                result.append(escaped.charAt(i));
                i++;
            }
        }
        return result.toString();
    }

    private static int findUnnestedClosingBrace(String s, int from) {
        for (int j = from; j < s.length(); j++) {
            char c = s.charAt(j);
            if (c == '{') return -1;
            if (c == '}') return j;
        }
        return -1;
    }

    public static String quotedGroovyString(String value) {
        return "(\"\"\"" + escapeGroovy(value) + "\"\"\").toString()";
    }

    public static String quotedGroovyStringWithSafeInterpolation(String value) {
        return "(\"\"\"" + escapeGroovyWithSafeInterpolation(value) + "\"\"\").toString()";
    }

    public static String quotedGroovyExpressionString(String value) {
        return "(\"\"\"" + escapeGroovyAsExpression(value) + "\"\"\").toString()";
    }

}