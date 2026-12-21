package org.rj.modelgen.bpmn.models.generation.multilevel.states;

import org.rj.modelgen.bpmn.component.BpmnComponentLibrary;
import org.rj.modelgen.bpmn.intrep.model.BoundaryEventAttachment;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.bpmn.intrep.model.ElementConnection;
import org.rj.modelgen.bpmn.intrep.model.ElementNode;
import org.rj.modelgen.bpmn.intrep.model.snapshot.InputMetadataPreserver;
import org.rj.modelgen.bpmn.models.generation.multilevel.data.ImpactAnalysisResult;
import org.rj.modelgen.llm.intrep.IntermediateModelParser;
import org.rj.modelgen.llm.models.generation.multilevel.data.MultiLevelModelStandardPayloadData;
import org.rj.modelgen.llm.state.ModelInterfaceSignal;
import org.rj.modelgen.llm.state.ModelInterfaceState;
import org.rj.modelgen.llm.statemodel.signals.common.CommonStateInterface;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;

import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.rj.modelgen.bpmn.generation.BpmnConstants.NodeTypes.PROCESS_CONFIG;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.NodeTypes.isStartEventType;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.SubProcessConfigConstants.SUBPROCESS;
import static org.rj.modelgen.llm.models.generation.multilevel.data.MultiLevelModelStandardPayloadData.SerializedReverseRender;

public class MergeScopedBpmnDetailLevelModel extends ModelInterfaceState implements CommonStateInterface {

    private static final Logger LOG = LoggerFactory.getLogger(MergeScopedBpmnDetailLevelModel.class);
    private final BpmnComponentLibrary componentLibrary;

    public MergeScopedBpmnDetailLevelModel() {
        this(new BpmnComponentLibrary());
    }

    public MergeScopedBpmnDetailLevelModel(BpmnComponentLibrary componentLibrary) {
        super(MergeScopedBpmnDetailLevelModel.class);
        this.componentLibrary = Objects.requireNonNull(componentLibrary);
    }

    @Override
    public String getDescription() {
        return "Merge scoped detail-level model fragments back into the full model";
    }

    @Override
    protected Mono<ModelInterfaceSignal> invokeAction(ModelInterfaceSignal modelInterfaceSignal) {
        mergeAffectedNodes();
        return outboundSignal(getSuccessSignalId()).mono();
    }

    private void mergeAffectedNodes() {
        final ImpactAnalysisResult impactAnalysis = getPayload().getOrElse(MultiLevelModelStandardPayloadData.ImpactAnalysis, (ImpactAnalysisResult) null);
        if (impactAnalysis == null) {
            LOG.debug("No impact analysis available - skipping merge");
            return;
        }

        // Full model: OriginalDetailLevelModel (retry) or SerializedReverseRender (copilot first pass)
        String originalModelContent = getPayload().getOrElse(MultiLevelModelStandardPayloadData.OriginalDetailLevelModel, (String) null);
        if (originalModelContent == null || originalModelContent.isBlank()) {
            originalModelContent = getPayload().getOrElse(SerializedReverseRender, (String) null);
        }

        final String generatedModelContent = getPayload().getOrElse(MultiLevelModelStandardPayloadData.DetailLevelModel, (String) null);

        if (originalModelContent == null || originalModelContent.isBlank() || generatedModelContent == null || generatedModelContent.isBlank()) {
            LOG.warn("Merge skipped - original model is {} and generated model is {}",
                    (originalModelContent == null || originalModelContent.isBlank()) ? "missing" : "present",
                    (generatedModelContent == null || generatedModelContent.isBlank()) ? "missing" : "present");
            return;
        }

        final var parser = new IntermediateModelParser<>(BpmnIntermediateModel.class);
        final var originalModel = parser.parse(originalModelContent).orElseDefault(null);
        final var generatedModel = parser.parse(generatedModelContent).orElseDefault(null);

        if (originalModel == null || generatedModel == null) {
            LOG.warn("Failed to parse original or generated model, skipping merge.");
            clearScopingData();
            return;
        }

        // Build lookup from ALL generated nodes (main process + subModels)
        Map<String, ElementNode> generatedNodesById = generatedModel.getAllNodesRecursive()
                .collect(Collectors.toMap(ElementNode::getId, Function.identity(), (a, b) -> b));

        // Index generated subModel nodes by subProcessId so new nodes can be routed to the correct subprocess
        Map<String, List<ElementNode>> generatedSubModelNodes = new HashMap<>();
        if (generatedModel.hasSubModels()) {
            for (BpmnIntermediateModel genSub : generatedModel.getSubModels()) {
                String subId = genSub.getSubProcessConfig() != null
                        ? genSub.getSubProcessConfig().getSubProcessId() : null;
                if (subId != null) {
                    generatedSubModelNodes.put(subId, new ArrayList<>(genSub.getNodes()));
                }
            }
        }
        routeFlatNewNodesToSubModels(originalModel, generatedNodesById, generatedSubModelNodes);

        String originalCommentary = generatedModel.getCommentary();
        generatedModel.setCommentary(null);
        getPayload().put(MultiLevelModelStandardPayloadData.ScopedDetailLevelModel, generatedModel.serialize());
        generatedModel.setCommentary(originalCommentary);

        // removeNodeIds is the explicit authority on deletions; an unreturned affected node is restored unchanged -
        // unless the edit left it unreachable (see removeUnreachableRestoredNodes), in which case it was implicitly replaced.
        Set<String> removeIds = new HashSet<>(impactAnalysis.getRemoveNodeIds());
        Set<String> affectedIds = new HashSet<>(impactAnalysis.getAffectedNodeIds());

        restoreDroppedEventNames(originalModel, generatedNodesById.values());

        // Merge main process nodes
        Set<String> processedIds = new HashSet<>();
        Set<String> originalSubModelNodeIds = !originalModel.hasSubModels() ? Set.of() : originalModel.getSubModels().stream()
                .flatMap(sub -> sub.getNodes().stream())
                .map(ElementNode::getId)
                .collect(Collectors.toSet());
        List<ElementNode> mainProcessCandidates = generatedNodesById.values().stream()
                .filter(node -> !originalSubModelNodeIds.contains(node.getId()))
                .filter(node -> !isInAnyGeneratedSubModel(node.getId(), generatedSubModelNodes))
                .toList();
        List<ElementNode> mergedNodes = mergeNodeLists(originalModel.getNodes(), generatedNodesById, removeIds, affectedIds, processedIds, mainProcessCandidates, "main process");
        int restoredCount = (int) mergedNodes.stream()
                .filter(node -> !generatedNodesById.containsKey(node.getId()))
                .count();
        generatedModel.setNodes(mergedNodes);
        if (generatedModel.getSubProcessConfig() == null) {
            generatedModel.setSubProcessConfig(originalModel.getSubProcessConfig());
        }

        // Merge subModels
        List<BpmnIntermediateModel> mergedSubModels = new ArrayList<>();
        Set<String> processedSubIds = new HashSet<>();

        if (originalModel.hasSubModels()) {
            for (BpmnIntermediateModel subModel : originalModel.getSubModels()) {
                String subId = subModel.getSubProcessConfig() != null
                        ? subModel.getSubProcessConfig().getSubProcessId() : null;
                if (subId != null) processedSubIds.add(subId);

                BpmnIntermediateModel mergedSub = new BpmnIntermediateModel();
                mergedSub.setSubProcessConfig(subModel.getSubProcessConfig());
                mergedSub.setCommentary(subModel.getCommentary());

                List<ElementNode> subModelCandidates = generatedSubModelNodes.getOrDefault(subId, List.of());
                List<ElementNode> mergedSubNodes = mergeNodeLists(subModel.getNodes(), generatedNodesById, removeIds, affectedIds, processedIds, subModelCandidates, "subprocess '" + subId + "'");

                mergedSub.setNodes(mergedSubNodes);
                mergedSubModels.add(mergedSub);
            }
        }

        if (generatedModel.hasSubModels()) {
            for (BpmnIntermediateModel genSub : generatedModel.getSubModels()) {
                String subId = genSub.getSubProcessConfig() != null
                        ? genSub.getSubProcessConfig().getSubProcessId() : null;
                if (subId != null && !processedSubIds.contains(subId)) {
                    mergedSubModels.add(genSub);
                    LOG.info("Added new subprocess '{}' from LLM generation", subId);
                }
            }
        }

        if (!mergedSubModels.isEmpty()) {
            generatedModel.setSubModels(mergedSubModels);
        }

        if (originalModel.getCommentary() != null && !originalModel.getCommentary().isBlank()) {
            generatedModel.setCommentary(originalModel.getCommentary());
        }

        LOG.info("Merge complete: {} unaffected nodes restored, {} affected from generation, {} removed. Final: {} nodes.",
                restoredCount, generatedNodesById.size(), removeIds.size(), mergedNodes.size());

        // A retry model can already have lost metadata; the imported baseline remains authoritative.
        String sourceContent = getPayload().getOrElse(SerializedReverseRender, (String) null);
        if (sourceContent != null && !sourceContent.isBlank()) {
            BpmnIntermediateModel sourceModel = new IntermediateModelParser<>(BpmnIntermediateModel.class).parse(sourceContent)
                    .orElseThrow(e -> new IllegalStateException("Could not parse source model for metadata preservation: " + e));
            restoreSourceMetadata(sourceModel, generatedModel);
        }
        // Store merged model and clear scoping data for a fresh cycle
        final String mergedModelContent = generatedModel.serialize();
        getPayload().put(MultiLevelModelStandardPayloadData.DetailLevelModel, mergedModelContent);
        recordAudit("full-dl", mergedModelContent);
        clearScopingData();
    }

    private void restoreSourceMetadata(BpmnIntermediateModel sourceModel, BpmnIntermediateModel generatedModel) {
        Map<String, ElementNode> originals = sourceModel.getAllNodesRecursive()
                .collect(Collectors.toMap(ElementNode::getId, Function.identity(), (a, b) -> a));
        generatedModel.getAllNodesRecursive().forEach(node -> {
            ElementNode source = originals.get(node.getId());
            if (source == null || !Objects.equals(source.getElementType(), node.getElementType())) {
                InputMetadataPreserver.discard(node.getInputs(), componentLibrary);
                return;
            }
            InputMetadataPreserver.restore(source.getInputs(), node.getInputs(), componentLibrary, node.getUniqueElementIdName());
            if (source.getEvents() == null || node.getEvents() == null) return;
            node.getEvents().forEach(event -> source.getEvents().stream()
                    .filter(old -> Objects.equals(old.getId(), event.getId()) && Objects.equals(old.getEventType(), event.getEventType()))
                    .findFirst().ifPresent(old -> InputMetadataPreserver.restore(old.getInputs(), event.getInputs(), componentLibrary, node.getUniqueElementIdName())));
        });
    }

    // Shared by the main process and each subModel: restore unaffected nodes from originalNodes, adopt their
    // regenerated counterparts, append newCandidates not already accounted for, then sanitize and prune. processedIds
    // is shared across all calls for one merge so a node id is never added twice across scopes.
    private List<ElementNode> mergeNodeLists(List<ElementNode> originalNodes, Map<String, ElementNode> generatedNodesById, Set<String> removeIds,
                                             Set<String> affectedIds, Set<String> processedIds, Collection<ElementNode> newCandidates, String scopeLabel) {
        List<ElementNode> mergedNodes = new ArrayList<>();
        Set<String> restoredIds = new HashSet<>();

        for (ElementNode originalNode : originalNodes) {
            String id = originalNode.getId();
            if (removeIds.contains(id)) continue;
            ElementNode merged = generatedNodesById.getOrDefault(id, originalNode);
            if (merged == originalNode && affectedIds.contains(id)) restoredIds.add(id);
            mergedNodes.add(merged);
            processedIds.add(id);
        }

        for (ElementNode candidate : newCandidates) {
            if (!processedIds.contains(candidate.getId()) && !removeIds.contains(candidate.getId())) {
                mergedNodes.add(candidate);
                processedIds.add(candidate.getId());
                LOG.info("Added new node '{}' ({}) to {}", candidate.getName(), candidate.getId(), scopeLabel);
            }
        }

        if (Boolean.TRUE.equals(getPayload().get(MultiLevelModelStandardPayloadData.MergedModelValidation))) {
            keepTheStructureOfTheMergedModel(mergedNodes, originalNodes, scopeLabel);
        }

        if (!removeIds.isEmpty()) {
            int danglingRemoved = sanitizeConnections(mergedNodes, removeIds);
            if (danglingRemoved > 0) {
                LOG.warn("Removed {} dangling connection(s) referencing removed node IDs: {}", danglingRemoved, removeIds);
            }
        }

        removeUnreachableRestoredNodes(mergedNodes, restoredIds, processedIds);

        return mergedNodes;
    }

    // The retry of a merged model fixes the variables the subproblems disagree on; the structure was validated when each subproblem was generated, so it is not the retry's to change.
    private static void keepTheStructureOfTheMergedModel(List<ElementNode> mergedNodes, List<ElementNode> originalNodes, String scopeLabel) {
        final Map<String, ElementNode> originalsById = originalNodes.stream()
                .filter(node -> node.getId() != null)
                .collect(Collectors.toMap(ElementNode::getId, Function.identity(), (a, b) -> a));
        mergedNodes.removeIf(node -> {
            final ElementNode original = originalsById.get(node.getId());
            if (original == null) {
                LOG.warn("Node '{}' added to {} by the retry of the merged model is left out", node.getId(), scopeLabel);
                return true;
            }
            if (original != node) restoreConnections(node, original);
            return false;
        });
    }

    private static void restoreConnections(ElementNode node, ElementNode original) {
        node.setConnectedTo(original.getConnectedTo() == null ? List.of() : new ArrayList<>(original.getConnectedTo()));
        if (node.getEvents() == null || original.getEvents() == null) return;
        node.getEvents().forEach(event -> original.getEvents().stream()
                .filter(originalEvent -> Objects.equals(originalEvent.getId(), event.getId())).findFirst()
                .ifPresent(originalEvent -> event.setConnectedTo(originalEvent.getConnectedTo() == null ? List.of() : new ArrayList<>(originalEvent.getConnectedTo()))));
    }

    // The LLM can implicitly replace an affected node under a new id without listing it in removeNodeIds; a restored
    // node no longer reachable from a start event is such an orphan (with any chain behind it) and would fail graph validation.
    private static void removeUnreachableRestoredNodes(List<ElementNode> mergedNodes, Set<String> restoredIds, Set<String> processedIds) {
        if (restoredIds.isEmpty()) return;
        Map<String, ElementNode> nodesById = mergedNodes.stream()
                .filter(node -> node.getId() != null)
                .collect(Collectors.toMap(ElementNode::getId, Function.identity(), (a, b) -> a));
        Deque<String> toVisit = mergedNodes.stream()
                .filter(node -> isStartEventType(node.getElementType()))
                .map(ElementNode::getId)
                .collect(Collectors.toCollection(ArrayDeque::new));
        // Without a start event there is nothing to measure reachability from.
        if (toVisit.isEmpty()) return;
        Set<String> reachable = new HashSet<>(toVisit);
        while (!toVisit.isEmpty()) {
            ElementNode node = nodesById.get(toVisit.pop());
            if (node == null) continue;
            for (String targetId : flowTargets(node)) {
                if (reachable.add(targetId)) toVisit.push(targetId);
            }
        }
        Set<String> orphaned = mergedNodes.stream()
                .filter(node -> restoredIds.contains(node.getId()))
                .filter(node -> !reachable.contains(node.getId()))
                .filter(node -> !PROCESS_CONFIG.equalsIgnoreCase(node.getElementType()) && !SUBPROCESS.equals(node.getElementType()))
                .map(ElementNode::getId)
                .collect(Collectors.toSet());
        if (orphaned.isEmpty()) return;
        LOG.warn("Dropping {} restored node(s) left unreachable by the edit (implicitly replaced, not explicitly removed): {}", orphaned.size(), orphaned);
        mergedNodes.removeIf(node -> orphaned.contains(node.getId()));
        processedIds.removeAll(orphaned);
    }

    // Boundary event flows leave from their host, so their targets are reachable through it.
    private static List<String> flowTargets(ElementNode node) {
        List<String> targets = new ArrayList<>();
        Optional.ofNullable(node.getConnectedTo()).orElseGet(List::of).forEach(connection -> targets.add(connection.getTargetNode()));
        Optional.ofNullable(node.getEvents()).orElseGet(List::of).forEach(event ->
                Optional.ofNullable(event.getConnectedTo()).orElseGet(List::of).forEach(connection -> targets.add(connection.getTargetNode())));
        return targets;
    }

    // The LLM may drop an unattached boundary/intermediate event's name when it echoes the node back unchanged.
    private void restoreDroppedEventNames(BpmnIntermediateModel originalModel, Collection<ElementNode> generatedNodes) {
        Map<String, ElementNode> originalById = originalModel.getAllNodesRecursive()
                .collect(Collectors.toMap(ElementNode::getId, Function.identity(), (a, b) -> a));
        for (ElementNode generated : generatedNodes) {
            ElementNode original = originalById.get(generated.getId());
            if (original == null || generated.getEvents() == null || original.getEvents() == null) continue;
            for (var event : generated.getEvents()) {
                if (event.getName() != null) continue;
                original.getEvents().stream()
                        .filter(e -> Objects.equals(e.getId(), event.getId()))
                        .findFirst()
                        .ifPresent(originalEvent -> event.setName(originalEvent.getName()));
            }
        }
    }

    // A node added inside an existing subprocess can come back without its subprocess. Sequence flows cannot cross a
    // subprocess boundary, so a new node linked to a subprocess's nodes, directly or through other new nodes, belongs to it.
    private void routeFlatNewNodesToSubModels(BpmnIntermediateModel originalModel, Map<String, ElementNode> generatedNodesById,
                                              Map<String, List<ElementNode>> generatedSubModelNodes) {
        if (!originalModel.hasSubModels()) return;

        Set<String> originalIds = originalModel.getAllNodesRecursive().map(ElementNode::getId).collect(Collectors.toSet());
        Map<String, Set<String>> linkedIds = new HashMap<>();
        for (ElementNode node : generatedNodesById.values()) {
            for (String targetId : connectionTargets(node)) {
                linkedIds.computeIfAbsent(node.getId(), id -> new LinkedHashSet<>()).add(targetId);
                linkedIds.computeIfAbsent(targetId, id -> new LinkedHashSet<>()).add(node.getId());
            }
        }

        for (BpmnIntermediateModel sub : originalModel.getSubModels()) {
            String subId = sub.getSubProcessConfig() != null ? sub.getSubProcessConfig().getSubProcessId() : null;
            if (subId == null) continue;
            Deque<String> toVisit = sub.getNodes().stream().map(ElementNode::getId).collect(Collectors.toCollection(ArrayDeque::new));
            while (!toVisit.isEmpty()) {
                for (String linkedId : linkedIds.getOrDefault(toVisit.pop(), Set.of())) {
                    ElementNode newNode = generatedNodesById.get(linkedId);
                    if (newNode == null || originalIds.contains(linkedId) || isInAnyGeneratedSubModel(linkedId, generatedSubModelNodes)) continue;
                    generatedSubModelNodes.computeIfAbsent(subId, id -> new ArrayList<>()).add(newNode);
                    toVisit.push(linkedId);
                    LOG.info("New node '{}' ({}) was returned without its subprocess; placing it in subprocess '{}' by its connections", newNode.getName(), newNode.getId(), subId);
                }
            }
        }
    }

    private static Set<String> connectionTargets(ElementNode node) {
        Set<String> targets = new HashSet<>();
        if (node.getConnectedTo() != null) node.getConnectedTo().forEach(conn -> targets.add(conn.getTargetNode()));
        if (node.getEvents() != null) {
            for (BoundaryEventAttachment event : node.getEvents()) {
                if (event.getConnectedTo() != null) event.getConnectedTo().forEach(conn -> targets.add(conn.getTargetNode()));
            }
        }
        targets.remove(null);
        return targets;
    }

    private boolean isInAnyGeneratedSubModel(String nodeId, Map<String, List<ElementNode>> generatedSubModelNodes) {
        return generatedSubModelNodes.values().stream()
                .anyMatch(nodes -> nodes.stream().anyMatch(n -> n.getId().equals(nodeId)));
    }

    private int sanitizeConnections(List<ElementNode> nodes, Set<String> removedIds) {
        int count = 0;
        for (ElementNode node : nodes) {
            Collection<ElementConnection> connections = node.getConnectedTo();
            if (connections == null || connections.isEmpty()) continue;
            int before = connections.size();
            connections.removeIf(conn -> removedIds.contains(conn.getTargetNode()));
            count += (before - connections.size());
        }
        return count;
    }

    private void clearScopingData() {
        getPayload().remove(MultiLevelModelStandardPayloadData.OriginalDetailLevelModel);
        getPayload().remove(MultiLevelModelStandardPayloadData.ImpactAnalysis);
        getPayload().remove(MultiLevelModelStandardPayloadData.ImpactAnalysisMaskingInstructions);
        getPayload().remove(MultiLevelModelStandardPayloadData.ScopedDetailLevelModel);
    }
}
