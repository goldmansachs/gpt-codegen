package org.rj.modelgen.bpmn.intrep.model.snapshot;

import org.camunda.bpm.model.bpmn.BpmnModelInstance;
import org.camunda.bpm.model.bpmn.instance.Definitions;
import org.camunda.bpm.model.xml.instance.DomDocument;
import org.camunda.bpm.model.xml.instance.DomElement;
import org.camunda.bpm.model.xml.instance.ModelElementInstance;
import org.rj.modelgen.bpmn.component.BpmnComponentLibrary;
import org.rj.modelgen.bpmn.intrep.model.BoundaryEventAttachment;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.bpmn.intrep.model.ElementNode;
import org.rj.modelgen.bpmn.intrep.model.ElementNodeInput;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.w3c.dom.Attr;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;

import javax.xml.XMLConstants;
import java.util.*;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import static org.camunda.bpm.model.bpmn.impl.BpmnModelConstants.ACTIVITI_NS;
import static org.camunda.bpm.model.bpmn.impl.BpmnModelConstants.CAMUNDA_NS;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.CallActivityTaskConstants.CAMUNDA_IN_ELEMENT;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.CallActivityTaskConstants.CAMUNDA_OUT_ELEMENT;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.CallActivityTaskConstants.SOURCE;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.CallActivityTaskConstants.SOURCE_EXPRESSION;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.CommonTaskConstants.ASYNC_INPUT;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.CommonTaskConstants.EXTENSION_ELEMENTS;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.CommonTaskConstants.RETRY_CYCLE_ELEMENT;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.ExecutionListenerConstants.EVENT_ATTR;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.ExecutionListenerConstants.EVENT_END;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.ExecutionListenerConstants.EVENT_START;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.ExecutionListenerConstants.EXECUTION_LISTENER_ELEMENT;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.Namespaces.FOX_NS;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.Namespaces.DEFAULT_NAMESPACE_URI;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.NodeTypes.PROCESS_CONFIG;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.SubProcessConfigConstants.SUBPROCESS;
import static org.rj.modelgen.bpmn.intrep.model.snapshot.SnapshotXml.*;

// Carries source BPMN content the detail-level model doesn't represent onto the rendered model; never removes rendered content.
public final class UnmodelledXmlMerger {

    private static final Logger LOG = LoggerFactory.getLogger(UnmodelledXmlMerger.class);

    // The camunda: prefix may be bound to ACTIVITI_NS or CAMUNDA_NS, and Camunda also reads its legacy fox: namespace, so matching treats the three as one namespace in both source and rendered documents.
    private static boolean sameNamespace(String a, String b) {
        if (Objects.equals(a, b)) return true;
        return isCamundaFamily(a) && isCamundaFamily(b);
    }

    private static boolean isCamundaFamily(String namespace) {
        return ACTIVITI_NS.equals(namespace) || CAMUNDA_NS.equals(namespace) || FOX_NS.equals(namespace);
    }

    private static final List<String> GENERIC_IDENTITY_ATTRIBUTES = List.of("id", "name", "event", "type", "target", "businessKey");

    // Not declared inputs, but renderer-produced from iteration config, so they count as managed.
    private static final ManagedXml MULTI_INSTANCE_MANAGED = ManagedXml.of(
            Set.of("isSequential", "collection", "elementVariable", "displayLabel"),
            Set.of("loopCardinality", "completionCondition"));

    // timeDuration/timeDate/timeCycle are mutually exclusive in the BPMN schema, so a timer kind switch must not restore the old one.
    private static final ManagedXml TIMER_MANAGED = ManagedXml.of(Set.of(), Set.of("timeDuration", "timeDate", "timeCycle"));

    // Only what the renderer writes into the platform namespace; other native Camunda config (candidateGroups, formKey,
    // inputOutput, ...) is unmodelled content and must be restored even on a touched node.
    private static final Set<String> PLATFORM_OWNED_ATTRIBUTES = Set.of(ASYNC_INPUT);
    private static final Set<String> PLATFORM_OWNED_ELEMENTS = Set.of(CAMUNDA_IN_ELEMENT, CAMUNDA_OUT_ELEMENT);

    // Written from the event's host and fields rather than from inputs, so input ownership alone would restore their source values.
    private static final Set<String> BOUNDARY_EVENT_OWNED_ATTRIBUTES = Set.of("attachedToRef", "cancelActivity", "name");

    private final BpmnReverseRenderSnapshot snapshot;
    private final BpmnComponentLibrary componentLibrary;
    private final List<String> identityAttributes;
    private final String componentNamespace;

    public UnmodelledXmlMerger(BpmnReverseRenderSnapshot snapshot, BpmnComponentLibrary componentLibrary) {
        this(snapshot, componentLibrary, List.of());
    }

    // extraIdentityAttributes are tried ahead of the generic ones.
    public UnmodelledXmlMerger(BpmnReverseRenderSnapshot snapshot, BpmnComponentLibrary componentLibrary, Collection<String> extraIdentityAttributes) {
        this(snapshot, componentLibrary, extraIdentityAttributes, DEFAULT_NAMESPACE_URI);
    }

    public UnmodelledXmlMerger(BpmnReverseRenderSnapshot snapshot, BpmnComponentLibrary componentLibrary,
                               Collection<String> extraIdentityAttributes, String componentNamespace) {
        this.snapshot = snapshot;
        this.componentLibrary = componentLibrary;
        this.componentNamespace = componentNamespace;
        List<String> combined = new ArrayList<>(extraIdentityAttributes == null ? List.of() : extraIdentityAttributes);
        combined.addAll(GENERIC_IDENTITY_ATTRIBUTES);
        this.identityAttributes = combined;
    }

    public void merge(BpmnModelInstance modelInstance, BpmnIntermediateModel model) {
        Map<String, Object> modelElements = indexModel(model);
        Map<String, String> eventHosts = indexEventHosts(model);
        for (var entry : snapshot.getNodes().entrySet()) {
            var nodeSnapshot = entry.getValue();
            if (nodeSnapshot.getElementXml() == null) continue;
            try {
                mergeNode(modelInstance, entry.getKey(), nodeSnapshot, modelElements, eventHosts);
            } catch (RuntimeException e) {
                LOG.warn("Could not carry over source content for element '{}'", entry.getKey(), e);
            }
        }
        try {
            mergeModelLevel(modelInstance);
        } catch (RuntimeException e) {
            LOG.warn("Could not carry over model-level source content", e);
        }
    }

    private void mergeNode(BpmnModelInstance modelInstance, String id, NodeSnapshot nodeSnapshot, Map<String, Object> modelElements,
                           Map<String, String> eventHosts) {
        boolean processConfig = PROCESS_CONFIG.equals(nodeSnapshot.getElementType());
        Object modelElement = processConfig ? modelElements.get(PROCESS_CONFIG) : modelElements.get(id);
        if (modelElement == null && !SUBPROCESS.equals(nodeSnapshot.getElementType())) return;
        if (!Objects.equals(elementType(modelElement, nodeSnapshot.getElementType()), nodeSnapshot.getElementType())) return;

        DomElement rendered = processConfig ? SnapshotXml.topLevelProcess(modelInstance) : domElement(modelInstance.getModelElementById(id));
        Element original = parseElement(nodeSnapshot.getElementXml());
        if (rendered == null || !original.getLocalName().equals(rendered.getLocalName())) return;

        Collection<String> extraManaged = modelElement instanceof ElementNode node ? node.getManagedXmlElements() : List.of();
        Map<String, Collection<String>> extraNestedManaged = modelElement instanceof ElementNode node ? node.getNestedManagedXmlElements() : Map.of();
        Set<String> sourceInputNames = nodeSnapshot.inputNames();
        Collection<String> extraManagedAttributes = modelElement instanceof ElementNode node ? node.getManagedXmlAttributes(sourceInputNames)
                : modelElement instanceof BoundaryEventAttachment ? BOUNDARY_EVENT_OWNED_ATTRIBUTES : List.of();
        Collection<String> unwrittenProperties = modelElement instanceof ElementNode node ? node.getUnwrittenAttributeProperties() : List.of();
        Set<String> currentInputNames = inputNamesOf(modelElement);
        ManagedXml managed = ManagedXml.of(componentLibrary.getComponentByName(nodeSnapshot.getElementType()).orElse(null), extraManaged, extraNestedManaged,
                extraManagedAttributes, input -> currentInputNames.contains(input.getName()) || sourceInputNames.contains(input.getName()), unwrittenProperties);
        boolean unchanged = isUnchanged(modelElement, eventHosts.get(id), nodeSnapshot, original);
        Set<Element> preserved = modelElement instanceof ElementNode node
                ? new HashSet<>(node.getPreservedSourceXmlElements(original)) : Set.of();
        mergeElement(original, rendered, managed, true, unchanged, preserved);
    }

    private static Set<String> inputNamesOf(Object modelElement) {
        List<ElementNodeInput> inputs = modelElement instanceof ElementNode node ? node.getInputs()
                : modelElement instanceof BoundaryEventAttachment event ? event.getInputs() : null;
        return inputs == null ? Set.of() : inputs.stream().map(ElementNodeInput::getName).collect(Collectors.toSet());
    }

    // Unchanged nodes have their source XML restored verbatim rather than only filling gaps.
    private static boolean isUnchanged(Object modelElement, String eventHostId, NodeSnapshot nodeSnapshot, Element original) {
        List<ElementNodeInput> currentInputs;
        String currentName;
        String stableIdName = null;
        if (modelElement instanceof ElementNode node) {
            if (!sameDescription(nodeSnapshot.getDescription(), node.getDescription())
                    || !Objects.equals(nodeSnapshot.getIterationConfig(), node.getIterationConfig())) {
                return false;
            }
            currentInputs = node.getInputs();
            currentName = node.getName();
            stableIdName = node.getUniqueElementIdName();
        } else if (modelElement instanceof BoundaryEventAttachment event) {
            if (!Objects.equals(original.getAttribute("attachedToRef"), eventHostId) || cancelsActivity(original) != event.isCancelActivity()) {
                return false;
            }
            currentInputs = event.getInputs();
            currentName = event.getName();
        } else {
            return false;
        }
        if (currentInputs == null || !nodeSnapshot.matchesInputs(currentInputs, stableIdName)) return false;
        // ElementNode.getName() falls back to the id when the source has no name attribute, so that's inconclusive.
        return !original.hasAttribute("name") || original.getAttribute("name").equals(currentName);
    }

    // cancelActivity defaults to true in the BPMN schema.
    private static boolean cancelsActivity(Element boundaryEvent) {
        return !boundaryEvent.hasAttribute("cancelActivity") || Boolean.parseBoolean(boundaryEvent.getAttribute("cancelActivity"));
    }

    private static boolean sameDescription(String recorded, String current) {
        return Objects.equals(recorded == null || recorded.isBlank() ? null : recorded, current == null || current.isBlank() ? null : current);
    }

    private void mergeElement(Element original, DomElement rendered, ManagedXml managed, boolean node, boolean unchanged) {
        mergeElement(original, rendered, managed, node, unchanged, Set.of());
    }

    private void mergeElement(Element original, DomElement rendered, ManagedXml managed, boolean node, boolean unchanged,
                              Set<Element> preserved) {
        mergeAttributes(original, rendered, managed, node, unchanged);

        List<Element> originalChildren = childElements(original);
        Set<DomElement> matched = new HashSet<>();
        Map<Element, DomElement> placed = new IdentityHashMap<>();
        for (Element child : originalChildren) {
            String localName = child.getLocalName();
            if (node && BPMN_NS.equals(child.getNamespaceURI()) && FLOW_CHILDREN.contains(localName)) continue;

            DomElement counterpart = findCounterpart(child, rendered.getChildElements(), matched);
            if (counterpart != null) {
                matched.add(counterpart);
                placed.put(child, counterpart);
                if (EXTENSION_ELEMENTS.equals(localName)) {
                    mergeElement(child, counterpart, managed, false, unchanged, preserved);
                } else if (localName.endsWith("EventDefinition") || localName.endsWith("LoopCharacteristics")) {
                    restoreId(child, counterpart);
                    ManagedXml nestedManaged = localName.endsWith("LoopCharacteristics") ? MULTI_INSTANCE_MANAGED
                            : "timerEventDefinition".equals(localName) ? TIMER_MANAGED
                            : ManagedXml.of(List.of());
                    mergeElement(child, counterpart, nestedManaged, false, unchanged);
                } else if (!node) {
                    mergeElement(child, counterpart, managed.within(localName), false, unchanged, preserved);
                }
                continue;
            }
            // Reconcile against an empty extensionElements so owned children the edit removed aren't restored.
            if (node && EXTENSION_ELEMENTS.equals(localName)) {
                DomElement candidate = rendered.getDocument().createElement(child.getNamespaceURI(), localName);
                mergeElement(child, candidate, managed, false, unchanged, preserved);
                if (!candidate.getChildElements().isEmpty()) {
                    placed.put(child, insertElement(candidate, rendered, previousPlaced(originalChildren, child, placed)));
                }
                continue;
            }
            if (!preserved.contains(child) && isOwned(child, managed, node, unchanged)) continue;
            placed.put(child, insertCopy(child, rendered, previousPlaced(originalChildren, child, placed)));
        }
    }

    private boolean isOwned(Element child, ManagedXml managed, boolean node, boolean unchanged) {
        // On an unchanged node a gap in owned content is pipeline noise, not an intentional removal.
        if (unchanged) return false;
        String localName = child.getLocalName();
        if (RETRY_CYCLE_ELEMENT.equals(localName) && isCamundaFamily(child.getNamespaceURI())) return managed.ownsElement(localName);
        if (isPlatformNamespace(child.getNamespaceURI())) {
            return EXECUTION_LISTENER_ELEMENT.equals(localName) ? isRendererWrittenListener(child) : PLATFORM_OWNED_ELEMENTS.contains(localName);
        }
        if (!isManagedNamespace(child.getNamespaceURI())) return false;
        if (node && !EXTENSION_ELEMENTS.equals(localName)) {
            return managed.ownsElement(localName) || "script".equals(localName) || "conditionExpression".equals(localName)
                    || "multiInstanceLoopCharacteristics".equals(localName);
        }
        return managed.ownsElement(localName);
    }

    private boolean isManagedNamespace(String namespace) {
        return namespace == null || BPMN_NS.equals(namespace)
                || Objects.equals(componentNamespace, namespace) || isCamundaFamily(namespace);
    }

    private static void restoreId(Element child, DomElement counterpart) {
        if (!child.hasAttribute("id")) return;
        String id = child.getAttribute("id");
        if (id.equals(counterpart.getAttribute("id"))) return;
        DomElement root = counterpart.getDocument().getRootElement();
        if (root != null && containsId(root, id)) return;
        counterpart.setAttribute("id", id);
    }

    private void mergeAttributes(Element original, DomElement rendered, ManagedXml managed, boolean node, boolean unchanged) {
        NamedNodeMap attributes = original.getAttributes();
        for (int i = 0; i < attributes.getLength(); i++) {
            Attr attr = (Attr) attributes.item(i);
            String namespace = attr.getNamespaceURI();
            if (XMLConstants.XMLNS_ATTRIBUTE_NS_URI.equals(namespace)) continue;
            String localName = attr.getLocalName();
            if (node && "id".equals(localName) && namespace == null) continue;

            boolean platformNamespace = isPlatformNamespace(namespace);
            boolean rendererOwned = platformNamespace && PLATFORM_OWNED_ATTRIBUTES.contains(localName);
            // Renderer-owned attributes use the rendered document's camunda: namespace so both writers agree;
            // passthrough content keeps the source namespace verbatim.
            String targetNamespace = rendererOwned ? camundaNamespaceOf(rendered) : namespace;
            boolean present = targetNamespace == null ? rendered.hasAttribute(localName) : rendered.hasAttribute(targetNamespace, localName);
            if (!unchanged && (present || (isManagedNamespace(namespace) && managed.ownsAttribute(localName)) || rendererOwned)) continue;

            String value = qualifiedValue(attr, rendered.getDocument());
            if (targetNamespace == null) rendered.setAttribute(localName, value);
            else rendered.setAttribute(targetNamespace, localName, value);
        }
    }

    // xsi:type is a QName resolved against the source's in-scope namespaces, which the rendered DOM may not declare the same way.
    private static String qualifiedValue(Attr attr, DomDocument document) {
        String value = attr.getValue();
        if (!XMLConstants.W3C_XML_SCHEMA_INSTANCE_NS_URI.equals(attr.getNamespaceURI()) || !"type".equals(attr.getLocalName())) return value;
        int colon = value.indexOf(':');
        if (!BPMN_NS.equals(attr.getOwnerElement().lookupNamespaceURI(colon < 0 ? null : value.substring(0, colon)))) return value;
        DomElement root = document.getRootElement();
        String prefix = root.lookupPrefix(BPMN_NS);
        if (prefix == null) {
            prefix = "bpmn";
            root.registerNamespace(prefix, BPMN_NS);
        }
        return prefix + ":" + value.substring(colon + 1);
    }

    private static boolean isPlatformNamespace(String namespace) {
        return ACTIVITI_NS.equals(namespace) || CAMUNDA_NS.equals(namespace);
    }

    private static String camundaNamespaceOf(DomElement rendered) {
        DomElement root = rendered.getDocument().getRootElement();
        return root != null && root.lookupPrefix(ACTIVITI_NS) != null ? ACTIVITI_NS : CAMUNDA_NS;
    }

    private DomElement findCounterpart(Element original, List<DomElement> candidates, Set<DomElement> matched) {
        String identity = identityAttribute(original);
        String identityValue = identity == null ? null : original.getAttribute(identity);
        boolean isExecutionListener = EXECUTION_LISTENER_ELEMENT.equals(original.getLocalName());
        String kind = isExecutionListener ? listenerKind(original::hasAttribute) : null;
        // The bare camunda:in/out "variables" marker has no identity attribute and must not match a named mapping.
        boolean isVariablesMarker = original.hasAttribute("variables");
        // A camunda:in/out mapping's identity is (source, sourceExpression, target) together.
        boolean isDataMapping = CAMUNDA_IN_ELEMENT.equals(original.getLocalName()) || CAMUNDA_OUT_ELEMENT.equals(original.getLocalName());
        for (DomElement candidate : candidates) {
            if (matched.contains(candidate) || !sameName(original, candidate)) continue;
            if (isExecutionListener && !kind.equals(listenerKind(candidate::hasAttribute))) continue;
            if (isVariablesMarker != candidate.hasAttribute("variables")) continue;
            if (isDataMapping && (!sameAttribute(original, candidate, SOURCE) || !sameAttribute(original, candidate, SOURCE_EXPRESSION))) continue;
            if (identity == null || identityValue.equals(candidate.getAttribute(identity))) return candidate;
        }
        // Camunda auto-assigns ids for these, so a stale source id never matches the fresh one; fall back to matching by position.
        if (identity != null && isAutoIdElement(original.getLocalName())) {
            return candidates.stream().filter(c -> !matched.contains(c) && sameName(original, c)).findFirst().orElse(null);
        }
        return null;
    }

    // Plain DOM getAttribute returns "" for an absent attribute while DomElement returns null.
    private static boolean sameAttribute(Element original, DomElement candidate, String attrName) {
        String candidateValue = candidate.getAttribute(attrName);
        return original.getAttribute(attrName).equals(candidateValue == null ? "" : candidateValue);
    }

    private static boolean isAutoIdElement(String localName) {
        return localName.endsWith("EventDefinition") || localName.endsWith("LoopCharacteristics");
    }

    // Reverse render models only the first script listener of a start or end event (entryScript/exitScript); the rest are not the renderer's.
    private static boolean isRendererWrittenListener(Element listener) {
        String event = listener.getAttribute(EVENT_ATTR);
        if (!EVENT_START.equals(event) && !EVENT_END.equals(event)) return false;
        for (Element sibling : childElements((Element) listener.getParentNode())) {
            if (EXECUTION_LISTENER_ELEMENT.equals(sibling.getLocalName()) && event.equals(sibling.getAttribute(EVENT_ATTR)) && hasScriptText(sibling)) {
                return sibling == listener;
            }
        }
        return false;
    }

    private static boolean hasScriptText(Element listener) {
        return childElements(listener).stream().anyMatch(c -> "script".equals(c.getLocalName()) && !c.getTextContent().isBlank());
    }

    private static String listenerKind(Predicate<String> hasAttribute) {
        if (hasAttribute.test("class")) return "class";
        if (hasAttribute.test("delegateExpression")) return "delegateExpression";
        if (hasAttribute.test("expression")) return "expression";
        return "script";
    }

    private String identityAttribute(Element element) {
        for (String identity : identityAttributes) {
            if (element.hasAttribute(identity) && !element.getAttribute(identity).isEmpty()) return identity;
        }
        return null;
    }

    private static boolean sameName(Element original, DomElement candidate) {
        return original.getLocalName().equals(candidate.getLocalName())
                && sameNamespace(original.getNamespaceURI(), candidate.getNamespaceURI());
    }

    private static DomElement previousPlaced(List<Element> siblings, Element child, Map<Element, DomElement> placed) {
        DomElement previous = null;
        for (Element sibling : siblings) {
            if (sibling == child) return previous;
            if (placed.containsKey(sibling)) previous = placed.get(sibling);
        }
        return previous;
    }

    private static DomElement insertCopy(Element source, DomElement parent, DomElement after) {
        return insertElement(copy(source, parent.getDocument()), parent, after);
    }

    // Only these precede incoming/outgoing in the BPMN schema; everything else follows them.
    private static final Set<String> BEFORE_FLOW_REFERENCES = Set.of("documentation", EXTENSION_ELEMENTS, "auditing", "monitoring", "categoryValueRef");

    private static DomElement afterFlowReferences(DomElement element, DomElement parent, DomElement after) {
        if (BEFORE_FLOW_REFERENCES.contains(element.getLocalName())) return after;
        List<DomElement> children = parent.getChildElements();
        DomElement lastFlowReference = null;
        for (DomElement child : children) {
            if (BPMN_NS.equals(child.getNamespaceURI()) && ("incoming".equals(child.getLocalName()) || "outgoing".equals(child.getLocalName()))) {
                lastFlowReference = child;
            }
        }
        if (lastFlowReference == null) return after;
        return after == null || children.indexOf(after) < children.indexOf(lastFlowReference) ? lastFlowReference : after;
    }

    private static DomElement insertElement(DomElement element, DomElement parent, DomElement after) {
        after = afterFlowReferences(element, parent, after);
        if (after != null) {
            parent.insertChildElementAfter(element, after);
        } else if (!parent.getChildElements().isEmpty()) {
            // BPMN schema requires extensionElements to precede incoming/outgoing, so insert first rather than append.
            parent.insertChildElementAfter(element, null);
        } else {
            parent.appendChild(element);
        }
        return element;
    }

    static DomElement copy(Element source, DomDocument document) {
        DomElement target = document.createElement(source.getNamespaceURI(), source.getLocalName());
        NamedNodeMap attributes = source.getAttributes();
        for (int i = 0; i < attributes.getLength(); i++) {
            Attr attr = (Attr) attributes.item(i);
            if (XMLConstants.XMLNS_ATTRIBUTE_NS_URI.equals(attr.getNamespaceURI())) continue;
            if (attr.getNamespaceURI() == null) target.setAttribute(attr.getLocalName(), attr.getValue());
            else target.setAttribute(attr.getNamespaceURI(), attr.getLocalName(), qualifiedValue(attr, document));
        }
        List<Element> children = childElements(source);
        if (children.isEmpty()) {
            boolean cdata = false;
            for (int i = 0; i < source.getChildNodes().getLength(); i++) {
                cdata |= source.getChildNodes().item(i).getNodeType() == Node.CDATA_SECTION_NODE;
            }
            String text = text(source);
            if (!text.isEmpty()) {
                if (cdata) target.addCDataSection(text);
                else target.setTextContent(text);
            }
        } else {
            for (Element child : children) target.appendChild(copy(child, document));
        }
        return target;
    }

    private void mergeModelLevel(BpmnModelInstance modelInstance) {
        var modelSnapshot = snapshot.getModel();
        Definitions definitions = modelInstance.getDefinitions();
        if (definitions == null) return;
        DomElement definitionsDom = definitions.getDomElement();

        if (modelSnapshot.getDefinitionsXml() != null) {
            Element originalDefinitions = parseElement(modelSnapshot.getDefinitionsXml());
            NamedNodeMap attributes = originalDefinitions.getAttributes();
            for (int i = 0; i < attributes.getLength(); i++) {
                Attr attr = (Attr) attributes.item(i);
                if (XMLConstants.XMLNS_ATTRIBUTE_NS_URI.equals(attr.getNamespaceURI())) continue;
                if (attr.getNamespaceURI() == null) definitionsDom.setAttribute(attr.getLocalName(), attr.getValue());
                else definitionsDom.setAttribute(attr.getNamespaceURI(), attr.getLocalName(), attr.getValue());
            }
        }

        for (String rootXml : modelSnapshot.getRootElementsXml()) {
            Element root = parseElement(rootXml);
            if (root.hasAttribute("id") && modelInstance.getModelElementById(root.getAttribute("id")) != null) continue;
            DomElement copy = copy(root, definitionsDom.getDocument());
            DomElement diagram = definitionsDom.getChildElements().stream()
                    .filter(c -> "BPMNDiagram".equals(c.getLocalName()))
                    .findFirst()
                    .orElse(null);
            if (diagram == null) {
                definitionsDom.appendChild(copy);
            } else {
                List<DomElement> children = definitionsDom.getChildElements();
                int index = children.indexOf(diagram);
                definitionsDom.insertChildElementAfter(copy, index > 0 ? children.get(index - 1) : null);
            }
        }

        DomElement collaboration = definitionsDom.getChildElements().stream()
                .filter(c -> "collaboration".equals(c.getLocalName()) && BPMN_NS.equals(c.getNamespaceURI()))
                .findFirst()
                .orElse(null);
        if (collaboration != null) {
            for (String artifactXml : modelSnapshot.getCollaborationArtifactsXml()) {
                appendArtifact(modelInstance, collaboration, parseElement(artifactXml));
            }
        }

        DomElement process = SnapshotXml.topLevelProcess(modelInstance);
        if (process != null) {
            for (String artifactXml : modelSnapshot.getProcessArtifactsXml()) {
                appendArtifact(modelInstance, process, parseElement(artifactXml));
            }
        }

        DomElement plane = findFirst(definitionsDom, BPMNDI_NS, "BPMNPlane");
        if (plane != null) {
            for (String shapeXml : modelSnapshot.getDiagramArtifactsXml()) {
                Element shape = parseElement(shapeXml);
                String element = shape.getAttribute("bpmnElement");
                if (containsId(definitionsDom, element) && !containsId(plane, shape.getAttribute("id"))) {
                    plane.appendChild(copy(shape, plane.getDocument()));
                }
            }
        }
    }

    private static DomElement findFirst(DomElement element, String namespace, String localName) {
        if (localName.equals(element.getLocalName()) && namespace.equals(element.getNamespaceURI())) return element;
        for (DomElement child : element.getChildElements()) {
            DomElement found = findFirst(child, namespace, localName);
            if (found != null) return found;
        }
        return null;
    }

    private static void appendArtifact(BpmnModelInstance modelInstance, DomElement parent, Element artifact) {
        if (artifact.hasAttribute("id") && modelInstance.getModelElementById(artifact.getAttribute("id")) != null) return;
        for (String reference : List.of("categoryValueRef", "sourceRef", "targetRef")) {
            if (artifact.hasAttribute(reference) && !referenceExists(modelInstance, parent, artifact.getAttribute(reference))) return;
        }
        parent.appendChild(copy(artifact, parent.getDocument()));
    }

    private static boolean referenceExists(BpmnModelInstance modelInstance, DomElement scope, String id) {
        if (modelInstance.getModelElementById(id) != null) return true;
        return containsId(scope.getRootElement(), id);
    }

    private static boolean containsId(DomElement element, String id) {
        if (id.equals(element.getAttribute("id"))) return true;
        for (DomElement child : element.getChildElements()) {
            if (containsId(child, id)) return true;
        }
        return false;
    }

    private static DomElement domElement(ModelElementInstance instance) {
        return instance == null ? null : instance.getDomElement();
    }

    private static String elementType(Object modelElement, String fallback) {
        if (modelElement instanceof ElementNode node) return node.getElementType();
        if (modelElement instanceof BoundaryEventAttachment event) return event.getEventType();
        return fallback;
    }

    private static Map<String, String> indexEventHosts(BpmnIntermediateModel model) {
        Map<String, String> hosts = new HashMap<>();
        model.getAllNodesRecursive().forEach(node -> Optional.ofNullable(node.getEvents()).orElseGet(List::of).forEach(event -> {
            if (event.getId() != null) hosts.putIfAbsent(event.getId(), node.getId());
        }));
        return hosts;
    }

    private static Map<String, Object> indexModel(BpmnIntermediateModel model) {
        Map<String, Object> elements = new HashMap<>();
        model.getAllNodesRecursive().forEach(node -> {
            if (node.getId() != null) elements.putIfAbsent(node.getId(), node);
            if (PROCESS_CONFIG.equals(node.getElementType())) elements.put(PROCESS_CONFIG, node);
            if (node.getEvents() != null) {
                node.getEvents().forEach(event -> {
                    if (event.getId() != null) elements.putIfAbsent(event.getId(), event);
                });
            }
        });
        return elements;
    }
}
