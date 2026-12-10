package org.rj.modelgen.bpmn.models.generation.validation;

import org.rj.modelgen.bpmn.component.BpmnComponent;
import org.rj.modelgen.bpmn.component.BpmnComponentLibrary;
import org.rj.modelgen.bpmn.intrep.model.BoundaryEventAttachment;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.bpmn.intrep.model.ElementConnection;
import org.rj.modelgen.bpmn.intrep.model.ElementNode;
import org.rj.modelgen.bpmn.intrep.model.ElementNodeInput;
import org.rj.modelgen.bpmn.script.PayloadPath;
import org.rj.modelgen.bpmn.script.ReadResolver;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.rj.modelgen.bpmn.generation.BpmnConstants.CommonTaskConstants.OUTPUT_SCRIPT_INPUT;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.CommonTaskConstants.OUTPUT_VAR_ATTR;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.CommonTaskConstants.RESPONSE_VAR;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.ExecutionListenerConstants.EXIT_SCRIPT_INPUT;

/**
 * Where generated node outputs can be read: only in the node directly after the producer and in its own exitScript.
 * A node's own output variable (e.g. a service task's {@code serviceResponse}, whose name the user chooses) is such an
 * output too, and its own outputScript also reads it by name, so reading it gives the plain variable rather than a payload read.
 * Names also written as payload variables are left to the payload, so a canonical read means the same thing either way.
 */
public final class GeneratedOutputScope {

    public static final String OUTPUT_VARIABLE_PLACEHOLDER = "${outputVariable}";

    /** Offers no generated outputs, e.g. for boundary event inputs, which reverse rendering never maps to outputs. */
    public static final GeneratedOutputScope NONE = new GeneratedOutputScope(Set.of());

    private final Map<String, Map<String, String>> fromPredecessors = new HashMap<>();
    private final Map<String, Set<String>> conflictingOutputs = new HashMap<>();
    private final Map<String, Map<String, String>> own = new HashMap<>();
    private final Map<String, String> ownVariables = new HashMap<>();
    private final Set<String> payloadRoots;

    private GeneratedOutputScope(Set<String> payloadRoots) {
        this.payloadRoots = payloadRoots;
    }

    public static GeneratedOutputScope of(BpmnIntermediateModel model, BpmnComponentLibrary componentLibrary) {
        GeneratedOutputScope scope = new GeneratedOutputScope(payloadWriteRoots(model));
        if (componentLibrary == null) return scope;
        scope.index(model.getNodes(), componentLibrary);
        if (model.hasSubModels()) {
            model.getSubModels().forEach(subModel -> scope.index(subModel.getNodes(), componentLibrary));
        }
        return scope;
    }

    private void index(List<ElementNode> nodes, BpmnComponentLibrary componentLibrary) {
        for (ElementNode node : nodes) {
            Map<String, String> outputs = outputsOf(componentLibrary, node.getElementType(), node);
            if (!outputs.isEmpty()) own.put(node.getId(), outputs);
            outputVariableOf(componentLibrary, node.getElementType(), node).ifPresent(variable -> ownVariables.put(node.getId(), variable));
            for (ElementConnection connection : Optional.ofNullable(node.getConnectedTo()).orElseGet(List::of)) {
                mergeDroppingConflicts(connection.getTargetNode(), outputs);
            }
            for (BoundaryEventAttachment event : Optional.ofNullable(node.getEvents()).orElseGet(List::of)) {
                Map<String, String> eventOutputs = outputsOf(componentLibrary, event.getEventType(), null);
                for (ElementConnection connection : Optional.ofNullable(event.getConnectedTo()).orElseGet(List::of)) {
                    mergeDroppingConflicts(connection.getTargetNode(), eventOutputs);
                }
            }
        }
    }

    // Predecessors offering the same output name with different paths depend on which branch ran, so the name is dropped permanently rather than picking one.
    private void mergeDroppingConflicts(String targetNodeId, Map<String, String> source) {
        Map<String, String> target = fromPredecessors.computeIfAbsent(targetNodeId, k -> new LinkedHashMap<>());
        Set<String> conflicts = conflictingOutputs.computeIfAbsent(targetNodeId, k -> new HashSet<>());
        source.forEach((name, path) -> {
            if (conflicts.contains(name)) return;
            String existing = target.putIfAbsent(name, path);
            if (existing != null && !existing.equals(path)) {
                target.remove(name);
                conflicts.add(name);
            }
        });
    }

    private static Map<String, String> outputsOf(BpmnComponentLibrary componentLibrary, String elementType, ElementNode producer) {
        Map<String, String> outputs = new LinkedHashMap<>();
        componentLibrary.getComponentByName(elementType).map(BpmnComponent::getGeneratedOutputs).ifPresent(declared -> {
            for (BpmnComponent.Variable output : declared) {
                if (output.getResolveValue() == null || output.getResolveValue().startsWith("payload.")) continue;
                outputs.put(output.getName(), resolveForProducer(output.getResolveValue(), producer));
            }
        });
        outputVariableOf(componentLibrary, elementType, producer).ifPresent(variable -> outputs.putIfAbsent(variable, variable));
        return outputs;
    }

    /** The variable a node stores its response in: its outputVariable input, or the default when unset. Empty for nodes without that input. */
    public static Optional<String> outputVariableOf(BpmnComponentLibrary componentLibrary, String elementType, ElementNode node) {
        if (node == null) return Optional.empty();
        boolean hasOutputVariable = componentLibrary.getComponentByName(elementType)
                .map(BpmnComponent::getRequiredInputs)
                .orElseGet(List::of).stream()
                .anyMatch(input -> OUTPUT_VAR_ATTR.equals(input.getName()));
        if (!hasOutputVariable) return Optional.empty();
        String variable = node.findInput(OUTPUT_VAR_ATTR).map(ElementNodeInput::getValue).filter(v -> !v.isBlank()).orElse(RESPONSE_VAR);
        return Optional.of(variable).filter(v -> v.matches("[A-Za-z_][A-Za-z0-9_]*"));
    }

    /** Fills in the producing node's output variable, e.g. {@code ${outputVariable}.statusLine.statusCode}. */
    public static String resolveForProducer(String resolveValue, ElementNode producer) {
        if (!resolveValue.contains(OUTPUT_VARIABLE_PLACEHOLDER)) return resolveValue;
        String outputVariable = producer == null ? RESPONSE_VAR : producer.findInput(OUTPUT_VAR_ATTR)
                .map(ElementNodeInput::getValue)
                .filter(v -> !v.isBlank())
                .orElse(RESPONSE_VAR);
        return resolveValue.replace(OUTPUT_VARIABLE_PLACEHOLDER, outputVariable);
    }

    /** Output name to executable path for the outputs an input of this node may read. */
    public Map<String, String> availableTo(String nodeId, String inputName) {
        Map<String, String> available = new LinkedHashMap<>(fromPredecessors.getOrDefault(nodeId, Map.of()));
        if (EXIT_SCRIPT_INPUT.equals(inputName)) available.putAll(own.getOrDefault(nodeId, Map.of()));
        available.keySet().removeAll(payloadRoots);
        return available;
    }

    /** A read of a node's own output variable through the payload (e.g. {@code payload.serviceResponse}) is written as the plain variable; assignments are left alone. */
    public String plainOwnVariableReads(String nodeId, String inputName, String script) {
        String ownVariable = ownVariables.get(nodeId);
        if (script == null || !OUTPUT_SCRIPT_INPUT.equals(inputName) || ownVariable == null || payloadRoots.contains(ownVariable)) return script;
        Pattern read = Pattern.compile("\\bpayload\\." + Pattern.quote(ownVariable) + "((?:\\.\\w+|\\[[^\\]]*\\])*+)(?!\\w)(?!\\s*(?:=(?!=)|\\+\\+|--|[-+*/]=))");
        return read.matcher(script).replaceAll(match -> Matcher.quoteReplacement(ownVariable + match.group(1)));
    }

    /** The outputs whose reads are rewritten when reverse rendering: a plain variable that is its own path needs no rewriting. */
    public Map<String, String> mappableTo(String nodeId, String inputName) {
        Map<String, String> available = new LinkedHashMap<>(availableTo(nodeId, inputName));
        available.entrySet().removeIf(entry -> entry.getKey().equals(entry.getValue()));
        return available;
    }

    public ReadResolver readResolver(String nodeId, String inputName) {
        Map<String, String> available = availableTo(nodeId, inputName);
        String ownVariable = ownVariables.get(nodeId);
        if (OUTPUT_SCRIPT_INPUT.equals(inputName) && ownVariable != null && !payloadRoots.contains(ownVariable)) {
            available = new LinkedHashMap<>(available);
            available.putIfAbsent(ownVariable, ownVariable);
        }
        return resolverFor(available);
    }

    /** Outputs that the source model offered to this input with a path this scope no longer gives it (e.g. a renamed producer output variable). */
    public Set<String> movedSince(GeneratedOutputScope source, String nodeId, String inputName) {
        Map<String, String> before = source.availableTo(nodeId, inputName);
        Map<String, String> now = availableTo(nodeId, inputName);
        return before.keySet().stream()
                .filter(name -> !before.get(name).equals(now.get(name)))
                .collect(Collectors.toSet());
    }

    /**
     * For an input unedited since reverse rendering: each read keeps the binding it had in the source, so a payload read stays
     * a payload read even if an output of that name is now in scope, and an output read follows the output's current path.
     */
    public ReadResolver readResolverKeepingBindings(GeneratedOutputScope source, String nodeId, String inputName) {
        Map<String, String> before = source.availableTo(nodeId, inputName);
        Map<String, String> now = availableTo(nodeId, inputName);
        Map<String, String> kept = new LinkedHashMap<>();
        before.keySet().forEach(name -> {
            if (now.containsKey(name)) kept.put(name, now.get(name));
        });
        return resolverFor(kept);
    }

    private static ReadResolver resolverFor(Map<String, String> outputs) {
        if (outputs.isEmpty()) return ReadResolver.PAYLOAD;
        return path -> {
            String root = PayloadPath.root(path);
            String outputPath = outputs.get(root);
            return outputPath != null ? outputPath + path.substring(root.length()) : ReadResolver.PAYLOAD.resolve(path);
        };
    }

    private static Set<String> payloadWriteRoots(BpmnIntermediateModel model) {
        Set<String> roots = new HashSet<>();
        model.getAllNodesRecursive().forEach(node -> collectWriteRoots(node.getInputs(), roots));
        return roots;
    }

    private static void collectWriteRoots(List<ElementNodeInput> inputs, Set<String> roots) {
        if (inputs == null) return;
        for (ElementNodeInput input : inputs) {
            if (input.hasProperties()) {
                collectWriteRoots(input.getProperties(), roots);
            } else if ("SCRIPT".equals(input.getVariableSource())) {
                BpmnScriptUtils.retrieveWriteVariables(input.getValue()).forEach(v -> roots.add(PayloadPath.root(v.getName())));
            }
        }
    }
}
