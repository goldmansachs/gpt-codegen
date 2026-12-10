package org.rj.modelgen.bpmn.models.generation.multilevel.states;

import org.rj.modelgen.bpmn.intrep.model.snapshot.NodeSnapshot;
import org.rj.modelgen.bpmn.component.BpmnComponent;
import org.rj.modelgen.bpmn.component.BpmnComponentLibrary;
import org.rj.modelgen.bpmn.component.common.BpmnComponentVariableType;
import org.rj.modelgen.bpmn.generation.BpmnConstants;
import org.rj.modelgen.bpmn.component.globalvars.library.BpmnGlobalVariableLibrary;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.bpmn.intrep.model.ElementConnection;
import org.rj.modelgen.bpmn.intrep.model.ElementNode;
import org.rj.modelgen.bpmn.intrep.model.ElementNodeInput;
import org.rj.modelgen.bpmn.intrep.model.assets.BpmnModelAssets;
import org.rj.modelgen.bpmn.intrep.model.assets.BpmnGeneratedTest;
import org.rj.modelgen.bpmn.intrep.model.assets.BpmnUIComponent;
import org.rj.modelgen.bpmn.intrep.model.assets.ElementNodeUnresolvedInput;
import org.rj.modelgen.bpmn.models.generation.multilevel.BpmnMultiLevelGenerationModel;
import org.rj.modelgen.bpmn.models.generation.validation.GeneratedOutputScope;
import org.rj.modelgen.bpmn.models.generation.validation.PayloadVariable;
import org.rj.modelgen.bpmn.intrep.model.snapshot.BpmnReverseRenderSnapshot;
import org.rj.modelgen.bpmn.intrep.model.snapshot.InputKeys;
import org.rj.modelgen.bpmn.intrep.model.snapshot.RenderBaseline;
import org.rj.modelgen.bpmn.script.GroovyCanonicalConverter;
import org.rj.modelgen.bpmn.script.PayloadPath;
import org.rj.modelgen.bpmn.script.ReadResolver;
import org.rj.modelgen.llm.component.ComponentInputResolutionStrategy;
import org.rj.modelgen.llm.models.generation.multilevel.data.MultiLevelModelStandardPayloadData;
import org.rj.modelgen.llm.models.generation.multilevel.states.PrepareModelForRendering;
import org.rj.modelgen.llm.statemodel.data.common.StandardModelData;
import org.rj.modelgen.llm.util.Result;
import org.rj.modelgen.llm.util.Util;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;

import java.util.*;
import java.util.stream.Collectors;

import static org.rj.modelgen.bpmn.component.common.BpmnComponentInputSourceType.*;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.SubProcessConfigConstants.SUBPROCESS;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.NodeTypes.PROCESS_CONFIG;
import static org.rj.modelgen.bpmn.intrep.model.common.ElementNodeSharedUtils.generateRandomId;
import static org.rj.modelgen.bpmn.models.generation.validation.BpmnScriptUtils.*;

public class PrepareBpmnModelForRendering extends PrepareModelForRendering {

    private static final Logger LOG = LoggerFactory.getLogger(PrepareBpmnModelForRendering.class);
    private static final List<String> NODES_TO_IGNORE = List.of(PROCESS_CONFIG, SUBPROCESS);

    private final BpmnGlobalVariableLibrary globalVariableLibrary;

    public PrepareBpmnModelForRendering(BpmnGlobalVariableLibrary globalVariableLibrary) {
        this(globalVariableLibrary, PrepareBpmnModelForRendering.class);
    }

    public PrepareBpmnModelForRendering(BpmnGlobalVariableLibrary globalVariableLibrary, Class<? extends PrepareModelForRendering> cls) {
        super(cls);
        this.globalVariableLibrary = globalVariableLibrary;
    }

    public PrepareBpmnModelForRendering withInputKeyOverride(String inputKeyOverride) {
        this.inputKeyOverride = inputKeyOverride;
        return this;
    }

    @Override
    protected Mono<Result<Void, String>> executeLogic() {
        final var findModel = getModelData();
        if (findModel.isErr()) return Mono.just(Result.Err(findModel.getError()));
        final var model = findModel.getValue();
        final var modelAssets = getModelAssets();

        final var componentLibrary = getComponentLibrary();
        if (componentLibrary == null) return Mono.just(Result.Err("Cannot prepare model for rendering; no component library available"));
        final RenderBaseline baseline = RenderBaseline.of(getPayload().get(MultiLevelModelStandardPayloadData.ReverseRenderSnapshot),
                getPayload().get(MultiLevelModelStandardPayloadData.SerializedReverseRender));
        final GeneratedOutputScope outputScope = GeneratedOutputScope.of(model, componentLibrary);
        final GeneratedOutputScope sourceOutputScope = Util.tryDeserialize(getPayload().get(MultiLevelModelStandardPayloadData.SerializedReverseRender), BpmnIntermediateModel.class)
                .getValueIfPresent()
                .map(source -> GeneratedOutputScope.of(source, componentLibrary))
                .orElse(GeneratedOutputScope.NONE);

        // Collect IDs of nodes targeted by boundary events — these are not orphans
        final Set<String> boundaryEventTargets = model.getNodes().stream()
                .filter(n -> n.getEvents() != null)
                .flatMap(n -> n.getEvents().stream())
                .filter(e -> e.getConnectedTo() != null)
                .flatMap(e -> e.getConnectedTo().stream())
                .map(org.rj.modelgen.bpmn.intrep.model.ElementConnection::getTargetNode)
                .collect(java.util.stream.Collectors.toSet());

        // Operations to be applied in order
        final List<Runnable> operations = new ArrayList<>(List.of(
                () -> restoreSequenceFlowIds(model, baseline),
                () -> removeInvalidNullNodes(model),
                () -> eliminateDuplicateConnections(model),
                () -> identifyOrphanedSubgraphs(model, node -> !NODES_TO_IGNORE.contains(node.getElementType())
                        && !boundaryEventTargets.contains(node.getId())),
                () -> resolveInputs(model, baseline, outputScope, sourceOutputScope),
                () -> addCustomOperations(model, baseline),
                () -> assignStableIdsToArrayInputs(model, baseline),
                () -> updateModelAssets(model, modelAssets)
        ));

        if (model.hasSubModels()) {
            for (var subModel : model.getSubModels()) {
                final var config = subModel.getSubProcessConfig();
                final String subModelName = config != null ? config.getSubProcessName() : "unknown";
                LOG.info("Preparing sub-model '{}' for rendering", subModelName);

                operations.add(() -> restoreSequenceFlowIds(subModel, baseline));
                operations.add(() -> removeInvalidNullNodes(subModel));
                operations.add(() -> eliminateDuplicateConnections(subModel));
                operations.add(() -> resolveInputs(subModel, baseline, outputScope, sourceOutputScope));
                // skip orphan detection for event subprocesses.
                final boolean isEventSubprocess = config != null && config.isTriggeredByEvent();
                if (!isEventSubprocess) {
                    operations.add(() -> {
                        final Set<String> subBoundaryTargets = subModel.getNodes().stream()
                                .filter(n -> n.getEvents() != null)
                                .flatMap(n -> n.getEvents().stream())
                                .filter(e -> e.getConnectedTo() != null)
                                .flatMap(e -> e.getConnectedTo().stream())
                                .map(ElementConnection::getTargetNode)
                                .collect(Collectors.toSet());
                        subBoundaryTargets.addAll(boundaryEventTargets);
                        identifyOrphanedSubgraphs(subModel, node -> !NODES_TO_IGNORE.contains(node.getElementType()) && !subBoundaryTargets.contains(node.getId()));
                    });
                } else {
                    LOG.debug("Skipping orphan detection for event subprocess '{}'", subModelName);
                }
            }
        }

        return execute(model, modelAssets, operations);
    }

    // sequenceFlowId isn't LLM-visible, so it's restored from the baseline before dedup relies on it; unmatched
    // connections are new and get a fresh id at render time.
    private void restoreSequenceFlowIds(BpmnIntermediateModel model, RenderBaseline baseline) {
        for (final var node : model.getNodes()) {
            restoreSequenceFlowIds(node.getId(), node.getConnectedTo(), baseline);
            if (node.getEvents() == null) continue;
            for (final var event : node.getEvents()) {
                restoreSequenceFlowIds(event.getId(), event.getConnectedTo(), baseline);
            }
        }
    }

    private void restoreSequenceFlowIds(String ownerId, Collection<ElementConnection> connections, RenderBaseline baseline) {
        baseline.restoreSequenceFlowIds(ownerId, connections);
    }

    // Identify any cases where a node is connected to another node via multiple edges, and remove the duplicate edges
    private void eliminateDuplicateConnections(BpmnIntermediateModel model) {
        for (final var node : model.getNodes()) {

            final var connections = node.getConnectedTo();
            if (connections == null) continue;
            // A connection's identity is the source flow id restored onto it, so two flows to one target (e.g. gateway branches)
            // stay distinct; a connection without one is new and adds nothing to a target that is already connected.
            final Set<String> targetsWithFlowId = connections.stream()
                    .filter(conn -> conn.getSequenceFlowId() != null)
                    .map(ElementConnection::getTargetNode)
                    .collect(Collectors.toSet());
            final Set<String> seen = new HashSet<>();
            final var distinctConnections = connections.stream()
                    .filter(conn -> conn.getSequenceFlowId() != null
                            ? seen.add(conn.getTargetNode() + "|" + conn.getSequenceFlowId())
                            : !targetsWithFlowId.contains(conn.getTargetNode()) && seen.add(conn.getTargetNode() + "|"))
                    .toList();
            if (distinctConnections.size() != connections.size()) {
                node.setConnectedTo(distinctConnections);
            }
        }
    }

    private void resolveInputs(BpmnIntermediateModel model, RenderBaseline baseline, GeneratedOutputScope scope, GeneratedOutputScope sourceScope) {
        final var componentLibrary = getComponentLibrary();
        for (final var node : model.getNodes()) {
            node.setOrigin(baseline.originOf(node.getId(), node.getElementType()));
            final var definitions = componentLibrary.getComponentByName(node.getElementType())
                    .map(BpmnComponent::getRequiredInputs)
                    .orElse(null);
            final var nodeSnapshot = baseline.snapshotOf(node).orElse(null);
            resolveInputList(node, node.isGenerated(), node.getInputs(), definitions, InputKeys.ROOT, node.getUniqueElementIdName(), scope, sourceScope, null, nodeSnapshot);

            if (node.getEvents() == null) continue;
            for (final var event : node.getEvents()) {
                event.setOrigin(baseline.originOf(event.getId(), event.getEventType()));
                final var eventDefinitions = componentLibrary.getComponentByName(event.getEventType())
                        .map(BpmnComponent::getRequiredInputs)
                        .orElse(null);
                final var eventSnapshot = baseline.snapshotOf(event.getId(), event.getEventType()).orElse(null);
                // Default injection is gated on the event's own origin, not the parent node's. Event inputs read the payload only,
                // as reverse rendering never maps them to generated outputs.
                resolveInputList(node, event.isGenerated(), event.getInputs(), eventDefinitions, InputKeys.ROOT, null,
                        GeneratedOutputScope.NONE, GeneratedOutputScope.NONE, null, eventSnapshot);
            }
        }
        resolveProcessConfigNodeId(model);
    }

    private void resolveInputList(ElementNode node, boolean isGenerated, List<ElementNodeInput> inputs, List<BpmnComponent.InputVariable> definitions,
                                  String parentKey, String stableIdName, GeneratedOutputScope scope, GeneratedOutputScope sourceScope, String topLevelInput,
                                  NodeSnapshot nodeSnapshot) {
        if (inputs == null) return;
        final var keys = InputKeys.keysFor(inputs, parentKey, stableIdName);
        for (int i = 0; i < inputs.size(); i++) {
            final var input = inputs.get(i);
            final var definition = findDefinition(definitions, input.getName());
            final String inputScope = topLevelInput != null ? topLevelInput : input.getName();
            if (input.hasProperties()) {
                resolveInputList(node, isGenerated, input.getProperties(), definition == null ? null : definition.getProperties(), keys.get(i), stableIdName, scope, sourceScope, inputScope, nodeSnapshot);
            } else {
                final boolean bareExpression = node.rendersBareExpression(input.getName());
                final var sourceValue = nodeSnapshot == null || input.getValue() == null
                        ? null : nodeSnapshot.findInput(keys.get(i), input.getValue(), input.getVariableSource()).orElse(null);
                if (sourceValue == null) {
                    if (SCRIPT.toString().equals(input.getVariableSource())) input.setValue(scope.plainOwnVariableReads(node.getId(), inputScope, input.getValue()));
                    resolveInputValue(isGenerated, input, definition, scope.readResolver(node.getId(), inputScope), bareExpression);
                } else if (readsAnyOf(input.getValue(), scope.movedSince(sourceScope, node.getId(), inputScope))) {
                    // Unedited, but the raw value hardcodes an output path that has since changed (e.g. a renamed output variable)
                    resolveInputValue(isGenerated, input, definition, scope.readResolverKeepingBindings(sourceScope, node.getId(), inputScope), bareExpression);
                } else {
                    // Unedited since reverse rendering: emit exactly what the source BPMN had
                    input.setValue(sourceValue.getRaw());
                }
            }
        }
    }

    private boolean readsAnyOf(String canonical, Set<String> outputNames) {
        if (outputNames.isEmpty()) return false;
        return new GroovyCanonicalConverter(globalVariableLibrary).literalReferences(canonical).stream()
                .anyMatch(reference -> outputNames.contains(PayloadPath.root(reference.path())));
    }

    private void resolveInputValue(boolean isGenerated, ElementNodeInput input, BpmnComponent.InputVariable inputDefinition, ReadResolver reads, boolean bareExpression) {
        var inputValue = input.getValue();
        var inputSource = input.getVariableSource();

        // If input is not provided but input definition has a default value, use it only if resolution strategy requires user involvement. Otherwise, keep the inferred value.
        if (Boolean.FALSE.equals(input.getIsProvided()) && isGenerated
                && inputDefinition != null && inputDefinition.getDefaultValue() != null
                && inputDefinition.getResolutionStrategy() != null
                && inputDefinition.getResolutionStrategy().requiresUserInvolvement()) {
            inputValue = inputDefinition.getDefaultValue();
        }

        if (SCRIPT.toString().equals(inputSource)) {
            inputValue = resolveScript(inputValue, globalVariableLibrary, reads, getComponentLibrary().getErrorThrowCall());

            // Hook for subclasses to add custom post-processing
            inputValue = postProcessScriptInput(input, inputValue);
        }

        if (EXPRESSION.toString().equals(inputSource) && inputValue != null) {
            inputValue = bareExpression
                    ? resolveBareExpression(inputValue, globalVariableLibrary, reads)
                    : resolveExpression(stripQuotes(inputValue), input.getName(), globalVariableLibrary, reads);
        }

        input.setValue(inputValue);
    }

    private void resolveProcessConfigNodeId(BpmnIntermediateModel model) {
        model.getNodes().stream()
                .filter(node -> PROCESS_CONFIG.equalsIgnoreCase(node.getElementType()))
                .findFirst()
                .ifPresent(node -> node.findInput(BpmnConstants.ProcessConfigConstants.PROCESS_ID)
                        .map(ElementNodeInput::getValue)
                        .filter(pid -> !pid.isBlank())
                        .ifPresent(node::setId));
    }

    private void assignStableIdsToArrayInputs(BpmnIntermediateModel model, RenderBaseline baseline) {
        var componentLibrary = getComponentLibrary();
        if (componentLibrary == null) return;

        for (var node : model.getNodes()) {
            if (node.getInputs() == null || node.getInputs().isEmpty()) continue;
            var component = componentLibrary.getComponentByName(node.getElementType()).orElse(null);
            if (component == null) continue;

            String stableIdName = node.getUniqueElementIdName();
            var nodeSnapshot = baseline.snapshotOf(node).orElse(null);
            ensureStableIdsAssigned(node.getInputs(), component, stableIdName, InputKeys.ROOT, nodeSnapshot);
        }
    }

    private static void ensureStableIdsAssigned(List<ElementNodeInput> inputs, BpmnComponent component, String stableIdName,
                                                 String parentKey, NodeSnapshot nodeSnapshot) {
        if (inputs == null || stableIdName == null) return;
        List<String> keys = InputKeys.keysFor(inputs, parentKey, stableIdName);
        for (int i = 0; i < inputs.size(); i++) {
            var input = inputs.get(i);
            if (input.hasProperties()) {
                boolean isArrayType = component.getInputVariable(input.getName())
                        .map(iv -> iv.getType() == BpmnComponentVariableType.Array)
                        .orElse(false);

                if (isArrayType && input.findProperty(stableIdName).isEmpty()
                        && !matchesUneditedSourceEntry(input, keys.get(i), nodeSnapshot)) {
                    var updatedProperties = new ArrayList<>(input.getProperties());
                    updatedProperties.add(ElementNodeInput.createConstant(stableIdName, generateRandomId()));
                    input.setProperties(updatedProperties);
                }

                for (var prop : input.getProperties()) {
                    if (prop.hasProperties()) {
                        ensureStableIdsAssigned(List.of(prop), component, stableIdName, keys.get(i), nodeSnapshot);
                    }
                }
            }
        }
    }

    // An unedited source entry that genuinely had no stable id must not get one minted.
    private static boolean matchesUneditedSourceEntry(ElementNodeInput entry, String entryKey, NodeSnapshot nodeSnapshot) {
        if (nodeSnapshot == null || entry.getProperties() == null || entry.getProperties().isEmpty()) return false;
        for (var prop : entry.getProperties()) {
            if (prop.hasProperties() || prop.getValue() == null) return false;
            // resolveInputs already converted values to executable form, so match the snapshot's raw value, not its canonical one.
            String propKey = entryKey + "." + prop.getName();
            boolean matches = nodeSnapshot.getInputs().stream()
                    .anyMatch(snap -> propKey.equals(snap.getKey()) && prop.getValue().equals(snap.getRaw()));
            if (!matches) return false;
        }
        return true;
    }

    // Hook for subclasses; baseline is null for fresh generation.
    protected void addCustomOperations(BpmnIntermediateModel model, RenderBaseline baseline) {
        // No-op in base class; override in subclasses
    }

    private void updateModelAssets(BpmnIntermediateModel model, BpmnModelAssets modelAssets) {
        Collection<BpmnUIComponent> uiComponentsRaw = getPayload().get(MultiLevelModelStandardPayloadData.UIComponents);
        List<BpmnUIComponent> uiComponents = modelAssets.getUiComponents() != null ? modelAssets.getUiComponents() : new ArrayList<>();
        if (uiComponentsRaw != null) {
            uiComponents = new ArrayList<>(uiComponentsRaw); // Update UI components, if available
        }

        BpmnGeneratedTest generatedTestsRaw = getPayload().get(MultiLevelModelStandardPayloadData.GeneratedTests);
        BpmnGeneratedTest generatedTests = modelAssets.getGeneratedTests() != null ? modelAssets.getGeneratedTests() : null;
        if (generatedTestsRaw != null) {
            generatedTests = generatedTestsRaw; // Update generated tests, if available
        }

        List<ElementNodeUnresolvedInput> unresolvedInputs = identifyUnresolvedInputs(model, getComponentLibrary());

        Collection<PayloadVariable> processVarsRaw = getPayload().get(MultiLevelModelStandardPayloadData.ProcessVariables);
        List<PayloadVariable> startingPayload = modelAssets.getStartingPayload() != null ? modelAssets.getStartingPayload() : new ArrayList<>();
        if (processVarsRaw != null) {
            startingPayload = processVarsRaw.stream().toList();
        }

        modelAssets.setStartingPayload(startingPayload);
        modelAssets.setUiComponents(uiComponents);
        modelAssets.setGeneratedTests(generatedTests);
        modelAssets.setUnresolvedInputs(unresolvedInputs);
        getPayload().put(StandardModelData.ModelAssets.toString(), modelAssets);
    }

    static List<ElementNodeUnresolvedInput> identifyUnresolvedInputs(BpmnIntermediateModel model, BpmnComponentLibrary componentLibrary) {
        List<ElementNodeUnresolvedInput> unresolvedInputs = new ArrayList<>();
        for (final var node : model.getNodes()) {
            if (node.getInputs() == null) continue;
            var component = componentLibrary.getComponentByName(node.getElementType());
            if (component.isEmpty()) continue;

            String uniqueIdName = node.getUniqueElementIdName();

            Map<String, Integer> occurrences = new HashMap<>();
            for (final var input : node.getInputs()) {
                String inputKey = buildInputKeySegment(input, component.get(), uniqueIdName, occurrences);
                identifyUnresolvedInputsProperties(component.get(), component.get().getRequiredInputs(), node, input, inputKey, uniqueIdName, unresolvedInputs);
            }
        }
        return unresolvedInputs;
    }


    private static void identifyUnresolvedInputsProperties(BpmnComponent component, List<BpmnComponent.InputVariable> definitions, ElementNode node, ElementNodeInput input, String inputKey, String uniqueIdPropertyName, List<ElementNodeUnresolvedInput> unresolvedInputs) {
        var definition = findDefinition(definitions, input.getName());
        if (input.hasProperties()) {
            Map<String, Integer> occurrences = new HashMap<>();
            var nestedDefinitions = definition == null ? null : definition.getProperties();
            for (var prop : input.getProperties()) {
                String propSegment = buildInputKeySegment(prop, component, uniqueIdPropertyName, occurrences);
                identifyUnresolvedInputsProperties(component, nestedDefinitions, node, prop, inputKey + "." + propSegment, uniqueIdPropertyName, unresolvedInputs);
            }
        } else if (Boolean.FALSE.equals(input.getIsProvided())) {
            if (definition == null) return;

            ComponentInputResolutionStrategy resolutionStrategy = definition.getResolutionStrategy();
            if (resolutionStrategy == null) return;

            String defaultValue = definition.getDefaultValue();
            String alias = Optional.ofNullable(definition.getAlias()).orElse(input.getName());

            if (resolutionStrategy.requiresUserInvolvement()) {
                unresolvedInputs.add(new ElementNodeUnresolvedInput(node.getId(), node.getElementType(), input.getName(), alias, input.getValue(), defaultValue, inputKey, resolutionStrategy));
            }
        }
    }

    private static BpmnComponent.InputVariable findDefinition(List<BpmnComponent.InputVariable> definitions, String inputName) {
        if (definitions == null || inputName == null) return null;
        return definitions.stream().filter(d -> inputName.equals(d.getName())).findFirst().orElse(null);
    }

    protected String postProcessScriptInput(ElementNodeInput input, String inputValue) {
        return inputValue;
    }

    private String getModelKey() {
        return Optional.ofNullable(inputKeyOverride).orElse(MultiLevelModelStandardPayloadData.DetailLevelModel.toString());
    }

    protected BpmnComponentLibrary getComponentLibrary() {
        return Optional.ofNullable(getModel())
                .map(m -> m.getAs(BpmnMultiLevelGenerationModel.class))
                .map(BpmnMultiLevelGenerationModel::getComponentLibrary)
                .orElse(null);
    }

    private Result<BpmnIntermediateModel, String> getModelData() {
        return Optional.ofNullable(getPayload().<String>get(getModelKey()))
                .map(serialized -> Util.tryDeserialize(serialized, BpmnIntermediateModel.class))
                .map(res -> res.mapErr(Exception::toString))
                .orElseGet(() -> Result.Err("No valid input model found"));
    }

    private BpmnModelAssets getModelAssets() {
        final var existingAssets = getPayload().<BpmnModelAssets>get(StandardModelData.ModelAssets.toString());
        if (existingAssets != null) {
            return existingAssets;
        }
        // Otherwise, create and persist a new model assets object
        final var assets = new BpmnModelAssets();
        getPayload().put(StandardModelData.ModelAssets.toString(), assets);
        return assets;
    }

    @Override
    public String getDescription() {
        return "Clean up BPMN model for rendering";
    }

}
