package org.rj.modelgen.bpmn.intrep.model;

import com.fasterxml.jackson.annotation.*;
import com.fasterxml.jackson.databind.annotation.JsonTypeIdResolver;
import org.camunda.bpm.model.bpmn.BpmnModelInstance;
import org.camunda.bpm.model.bpmn.builder.AbstractFlowNodeBuilder;
import org.camunda.bpm.model.bpmn.builder.StartEventBuilder;
import org.camunda.bpm.model.bpmn.instance.*;
import org.camunda.bpm.model.xml.instance.DomDocument;
import org.camunda.bpm.model.xml.instance.DomElement;
import org.camunda.bpm.model.xml.instance.ModelElementInstance;
import org.rj.modelgen.bpmn.component.BpmnComponent;
import org.rj.modelgen.bpmn.component.BpmnComponentLibrary;
import org.rj.modelgen.bpmn.component.globalvars.library.BpmnGlobalVariableLibrary;
import org.rj.modelgen.bpmn.intrep.model.assets.BpmnModelAssets;
import org.rj.modelgen.bpmn.intrep.model.rendering.*;
import org.rj.modelgen.bpmn.models.generation.validation.BpmnScriptUtils;
import org.rj.modelgen.llm.intrep.graph.GraphNode;
import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.w3c.dom.Element;

import static org.camunda.bpm.model.bpmn.impl.BpmnModelConstants.ACTIVITI_NS;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.CommonTaskConstants.*;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.ExecutionListenerConstants.*;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.Namespaces.FOX_NS;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.NodeTypes.PROCESS_CONFIG;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.NodeTypes.UNSUPPORTED_ELEMENT;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.ScriptTaskConstants.SCRIPT_FORMAT_GROOVY;
import static org.rj.modelgen.bpmn.intrep.model.ElementNodeInput.createInputFromAttribute;
import static org.rj.modelgen.bpmn.intrep.model.common.ElementNodeSharedUtils.extractAttributeValue;
import static org.rj.modelgen.bpmn.intrep.model.common.ElementNodeSharedUtils.getLookupName;
import static org.rj.modelgen.bpmn.models.generation.validation.BpmnScriptUtils.applyIsProvidedToAllInputs;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.SubProcessConfigConstants.SUBPROCESS_CALL_NODE;

@JsonIgnoreProperties(ignoreUnknown = true)
@JsonTypeInfo(
        use = JsonTypeInfo.Id.CUSTOM,
        include = JsonTypeInfo.As.EXISTING_PROPERTY,
        property = "elementType",
        visible = true)
@JsonTypeIdResolver(ElementNodeTypeIdResolver.class)
public class ElementNode implements GraphNode<String, String, ElementConnection> {
    private static final Logger LOG = LoggerFactory.getLogger(ElementNode.class.getName());

    protected String id;
    protected String name;
    protected String elementType;
    protected String description;
    protected List<ElementConnection> connectedTo;
    protected List<BoundaryEventAttachment> events;
    protected Map<String, Object> properties;
    protected List<ElementNodeInput> inputs;
    protected IterationConfig iterationConfig;
    protected NodeOrigin origin;

    public ElementNode() {
    }

    public ElementNode(String id, String name, String elementType) {
        this.id = id;
        this.name = name;
        this.elementType = elementType;
    }

    @Override
    public String getId() {
        return id;
    }

    @Override
    public void setId(String id) {
        this.id = id;
    }

    @Override
    public String getName() {
        return name;
    }

    @Override
    public void setName(String name) {
        this.name = name;
    }

    public String getElementType() {
        return elementType;
    }

    public void setElementType(String elementType) {
        this.elementType = elementType;
    }

    @JsonIgnore
    public boolean isSubprocessCallNode() {
        return SUBPROCESS_CALL_NODE.equals(elementType);
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    @Override
    public Collection<ElementConnection> getConnectedTo() {
        return connectedTo;
    }

    @Override
    public void setConnectedTo(Collection<ElementConnection> connections) {
        this.connectedTo = Optional.ofNullable(connections).map(ArrayList::new).orElse(null);
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public List<BoundaryEventAttachment> getEvents() {
        return events;
    }

    public void setEvents(List<BoundaryEventAttachment> events) {
        this.events = events;
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public Map<String, Object> getProperties() {
        return properties;
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public void setProperties(Map<String, Object> properties) {
        this.properties = properties;
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public List<ElementNodeInput> getInputs() {
        return inputs;
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public void setInputs(List<ElementNodeInput> inputs) {
        this.inputs = inputs;
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public IterationConfig getIterationConfig() {
        return iterationConfig;
    }

    public void setIterationConfig(IterationConfig iterationConfig) {
        this.iterationConfig = iterationConfig;
    }

    /** Set during render preparation; absent in models exchanged with the LLM. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public NodeOrigin getOrigin() {
        return origin;
    }

    public void setOrigin(NodeOrigin origin) {
        this.origin = origin;
    }

    @JsonIgnore
    public boolean isGenerated() {
        return NodeOrigin.isGenerated(origin);
    }

    @JsonIgnore
    public boolean isRepeatable() {
        return iterationConfig != null && iterationConfig.isConfigured();
    }

    /* Convenience methods */

    /**
     * Returns the attribute name used as a stable element ID for disambiguating repeating inputs
     * Override in subclasses to use a different ID property.
     */
    @JsonIgnore
    public String getUniqueElementIdName() {
        return ID_ATTR;
    }

    /** Extension elements rendered from inputs beyond the component's definitions; not carried over from source. */
    @JsonIgnore
    public Collection<String> getManagedXmlElements() {
        return List.of();
    }

    /** Source elements retained despite their names being owned by the renderer. */
    @JsonIgnore
    public Collection<Element> getPreservedSourceXmlElements(Element source) {
        return List.of();
    }

    /**
     * Attributes rendered on the node element under names the component's inputs don't declare; not carried over from source.
     * sourceInputNames are the inputs the source node had when reverse rendered, so ownership can follow what the source held.
     */
    @JsonIgnore
    public Collection<String> getManagedXmlAttributes(Collection<String> sourceInputNames) {
        return List.of();
    }

    /** Declared object-input properties whose attribute the renderer never writes, so a source attribute of that name is carried over. */
    @JsonIgnore
    public Collection<String> getUnwrittenAttributeProperties() {
        return List.of();
    }

    // As getManagedXmlElements() one level deeper, keyed by parent element name, for parents with no declared input.
    @JsonIgnore
    public Map<String, Collection<String>> getNestedManagedXmlElements() {
        return Map.of();
    }

    @JsonIgnore
    public Optional<ElementNodeInput> findInput(String name) {
        if (name == null || inputs == null) return Optional.empty();
        return getInputs().stream()
                .filter(input -> name.equals(input.getName()))
                .findFirst();
    }

    @JsonIgnore
    public List<ElementNodeInput> findAllInputs(String name) {
        if (name == null || inputs == null) return new ArrayList<>();
        return getInputs().stream()
                .filter(input -> name.equals(input.getName()))
                .toList();
    }

    @JsonIgnore
    public <B extends AbstractFlowNodeBuilder<B, E>, E extends FlowNode> BpmnModelInstance render(AbstractFlowNodeBuilder<B, E> builder, BpmnComponent elementDefinition, String namespace) {
        return builder.manualTask(id).name(name).done();
    }

    @JsonIgnore
    public void configureEventSubProcessStart(StartEventBuilder builder, BpmnModelInstance modelInstance) {
        // Override in start event node classes
    }


    public void reverseRenderModel(FlowNode flowNode, BpmnModelAssets modelAssets, String namespace, BpmnComponentLibrary componentLibrary, BpmnGlobalVariableLibrary globalVariableLibrary) {
        extractNodeMetadata(flowNode, namespace);

        extractConnections(flowNode, namespace);

        List<ElementNodeInput> nodeInputs = reverseRender(flowNode, namespace, componentLibrary, globalVariableLibrary);
        setInputs(nodeInputs.isEmpty() ? new ArrayList<>() : nodeInputs);

        BpmnComponent elementDefinition = componentLibrary.getComponentByName(elementType)
                .orElseThrow(() -> new IllegalStateException("No component definition found for element type: " + elementType));

        applyFormatValuesToAllInputs(getInputs(), componentLibrary, globalVariableLibrary);
        applyIsProvidedToAllInputs(id, getInputs(), modelAssets, elementDefinition, getUniqueElementIdName());
    }

    @JsonIgnore
    protected void extractConnections(FlowNode flowNode, String namespace) {
        if (flowNode.getOutgoing() != null) {
            this.connectedTo = flowNode.getOutgoing().stream()
                    .map(outgoing -> new ElementConnection(outgoing.getTarget().getId(), extractValue(outgoing.getDomElement(), namespace, "name"), outgoing.getId()))
                    .toList();
        }
    }

    @JsonIgnore
    public void reverseRenderModel(BpmnModelInstance model, BpmnModelAssets modelAssets, String namespace, BpmnComponentLibrary componentLibrary, BpmnGlobalVariableLibrary globalVariableLibrary) {
        // Override in subclasses that are not FlowNode-based (e.g. ProcessConfigNode)
    }

    /**
     * Extract all values from a FlowNode's DOM element based on the component library definition
     * Can be overridden to handle special task-specific inputs
     */
    @JsonIgnore
    protected List<ElementNodeInput> reverseRender(FlowNode flowNode, String namespace, BpmnComponentLibrary componentLibrary, BpmnGlobalVariableLibrary globalVariableLibrary) {
        List<ElementNodeInput> nodeInputs = new ArrayList<>();
        DomElement dom = flowNode.getDomElement();

        BpmnComponent elementDefinition = componentLibrary.getComponentByName(elementType)
                .orElseThrow(() -> new IllegalStateException("No component definition found for element type: " + elementType));

        for (BpmnComponent.InputVariable iv : elementDefinition.getRequiredInputs()) {
            List<ElementNodeInput> extracted = reverseRenderValues(dom, flowNode, namespace, iv);
            nodeInputs.addAll(extracted);
        }

        // Extract multi-instance loop characteristics as part of the reverse render
        extractMultiInstanceConfig(flowNode, namespace);

        return nodeInputs;
    }

    /**
     * Extract input variable values from the DOM. Returns a list because some inputs (like headers) may produce multiple ElementNodeInput entries.
     * If the input variable defines nested properties, they are traversed recursively to build a matching ElementNodeInput with nested properties.
     * Can be overridden to handle special task-specific inputs.
     */
    @JsonIgnore
    protected List<ElementNodeInput> reverseRenderValues(DomElement dom, FlowNode flowNode, String namespace, BpmnComponent.InputVariable iv) {
        String inputName = iv.getName();
        String lookupName = getLookupName(iv);

        if (iv.getProperties() != null && !iv.getProperties().isEmpty()) {
            List<ElementNodeInput> result = new ArrayList<>();
            List<DomElement> matchingElements = findChildElements(dom, lookupName);
            String stableIdName = getUniqueElementIdName();

            for (DomElement childElement : matchingElements) {
                ElementNodeInput entry = new ElementNodeInput();
                entry.setName(inputName);

                List<ElementNodeInput> subProperties = new ArrayList<>();
                for (BpmnComponent.InputVariable propDef : iv.getProperties()) {
                    subProperties.addAll(reverseRenderLeafValues(childElement, flowNode, namespace, propDef));
                }
                if (!subProperties.isEmpty()) {
                    // Only after a genuine property match, so an aliased element shared by another input variant isn't materialized just for its id.
                    if (stableIdName != null && childElement.hasAttribute(stableIdName)
                            && subProperties.stream().noneMatch(p -> stableIdName.equals(p.getName()))) {
                        subProperties.add(ElementNodeInput.createConstant(stableIdName, childElement.getAttribute(stableIdName)));
                    }
                    entry.setProperties(subProperties);
                    result.add(entry);
                }
            }
            return result;
        }

        return reverseRenderLeafValues(dom, flowNode, namespace, iv);
    }

    @JsonIgnore
    protected List<ElementNodeInput> reverseRenderLeafValues(DomElement dom, FlowNode flowNode, String namespace, BpmnComponent.InputVariable iv) {
        String inputName = iv.getName();

        if (ENTRY_SCRIPT_INPUT.equals(inputName) || EXIT_SCRIPT_INPUT.equals(inputName)) {
            String event = ENTRY_SCRIPT_INPUT.equals(inputName) ? EVENT_START : EVENT_END;
            String script = extractExecutionListenerScript(flowNode, event);
            return script != null ? List.of(createInputFromAttribute(inputName, script, true)) : new ArrayList<>();
        }

        // A text-content extension element rather than an attribute
        if (RETRY_CYCLE_INPUT.equals(inputName)) {
            ExtensionElements extensionElements = flowNode.getExtensionElements();
            if (extensionElements == null) return new ArrayList<>();
            return extensionElements.getDomElement().getChildElements().stream()
                    .filter(c -> RETRY_CYCLE_ELEMENT.equals(c.getLocalName()))
                    .findFirst()
                    .map(c -> List.of(createInputFromAttribute(inputName, c.getTextContent(), true)))
                    .orElseGet(ArrayList::new);
        }

        String lookupName = getLookupName(iv);

        List<ElementNodeInput> result = new ArrayList<>();
        String value = extractValue(dom, namespace, lookupName);
        if (value != null) {
            result.add(createInputFromAttribute(inputName, value, true));
        }
        return result;
    }

    @JsonIgnore
    private String extractExecutionListenerScript(FlowNode flowNode, String event) {
        ExtensionElements extensionElements = flowNode.getExtensionElements();
        if (extensionElements == null) return null;

        for (DomElement listener : extensionElements.getDomElement().getChildElements()) {
            if (!EXECUTION_LISTENER_ELEMENT.equals(listener.getLocalName())) continue;
            if (!event.equals(listener.getAttribute(EVENT_ATTR))) continue;

            for (DomElement script : listener.getChildElements()) {
                if (!SCRIPT_ELEMENT.equals(script.getLocalName())) continue;
                String text = script.getTextContent();
                if (text != null && !text.isBlank()) return text;
            }
        }
        return null;
    }

    @JsonIgnore
    protected void applyFormatValuesToAllInputs(List<ElementNodeInput> inputs, BpmnComponentLibrary componentLibrary, BpmnGlobalVariableLibrary globalVariableLibrary) {
        List<BpmnComponent.InputVariable> definitions = componentLibrary == null ? null : componentLibrary.getComponentByName(elementType)
                .map(BpmnComponent::getRequiredInputs)
                .orElse(null);
        applyFormatValuesToAllInputs(inputs, definitions, componentLibrary, globalVariableLibrary);
    }

    private void applyFormatValuesToAllInputs(List<ElementNodeInput> inputs, List<BpmnComponent.InputVariable> definitions,
                                              BpmnComponentLibrary componentLibrary, BpmnGlobalVariableLibrary globalVariableLibrary) {
        if (inputs == null) return;
        for (ElementNodeInput input : inputs) {
            BpmnComponent.InputVariable definition = findDefinition(definitions, input.getName());
            if (input.hasProperties()) {
                applyFormatValuesToAllInputs(input.getProperties(), definition == null ? null : definition.getProperties(), componentLibrary, globalVariableLibrary);
            } else {
                formatInputValue(input, definition, componentLibrary, globalVariableLibrary);
            }
        }
    }

    /**
     * Whether the named EXPRESSION input is written bare ({@code payload.requestId}) rather than as a template
     * ({@code ${payload.requestId}}) because whatever evaluates it wraps it in {@code ${...}} itself. The same input name
     * can be a template on another node type, so each node type decides for its own inputs.
     */
    public boolean rendersBareExpression(String inputName) {
        return false;
    }

    private static BpmnComponent.InputVariable findDefinition(List<BpmnComponent.InputVariable> definitions, String inputName) {
        if (definitions == null || inputName == null) return null;
        return definitions.stream().filter(d -> inputName.equals(d.getName())).findFirst().orElse(null);
    }

    @JsonIgnore
    protected void formatInputValue(ElementNodeInput input, BpmnComponent.InputVariable definition, BpmnComponentLibrary componentLibrary, BpmnGlobalVariableLibrary globalVariableLibrary) {
        BpmnScriptUtils.formatInputValue(input, definition, rendersBareExpression(input.getName()), componentLibrary, globalVariableLibrary);
    }

    @JsonIgnore
    protected void formatInputValue(ElementNodeInput input, BpmnComponentLibrary componentLibrary, BpmnGlobalVariableLibrary globalVariableLibrary) {
        BpmnComponent.InputVariable definition = componentLibrary == null ? null : componentLibrary.getComponentByName(elementType)
                .flatMap(component -> component.getInputVariable(input.getName()))
                .orElse(null);
        formatInputValue(input, definition, componentLibrary, globalVariableLibrary);
    }

    /**
     * Find all child elements with the given local name, searching both direct children
     * and children nested inside extensionElements blocks.
     */
    @JsonIgnore
    protected List<DomElement> findChildElements(DomElement parent, String elementName) {
        List<DomElement> result = new ArrayList<>();
        for (DomElement child : parent.getChildElements()) {
            if (elementName.equals(child.getLocalName())) {
                result.add(child);
            } else if (EXTENSION_ELEMENTS.equals(child.getLocalName())) {
                for (DomElement ext : child.getChildElements()) {
                    if (elementName.equals(ext.getLocalName())) {
                        result.add(ext);
                    }
                }
            }
        }

        return result;
    }

    /**
     * Extract a leaf value from a DOM element by name: tries attribute, then direct child element text,
     * then extension element text.
     */
    @JsonIgnore
    protected String extractValue(DomElement dom, String namespace, String lookupName) {
        String value = extractAttributeValue(dom, namespace, lookupName);
        if (value != null) return value;

        List<DomElement> children = findChildElements(dom, lookupName);
        if (!children.isEmpty()) {
            return children.get(0).getTextContent(); // at this point there is only one child element
        }
        return null;
    }

    @JsonIgnore
    protected ExtensionElements getExtensionElements(BaseElement elementInstance) {
        ExtensionElements extensionElements = elementInstance.getExtensionElements();
        if (extensionElements == null) {
            extensionElements = elementInstance.getModelInstance().newInstance(ExtensionElements.class);
            elementInstance.setExtensionElements(extensionElements);
        }
        return extensionElements;
    }

    @JsonIgnore
    public void configureTaskMetadata(BaseElement baseElement, String namespace) {
        // Stores node metadata on the model for lossless reverse rendering, where the BPMN attributes don't already carry it
        if (this.id != null && !this.id.equals(baseElement.getId())) {
            baseElement.setAttributeValueNs(namespace, ATTR_NODE_ID, this.id);
        }
        if (this.name != null && !this.name.equals(baseElement.getAttributeValue(ATTR_NODE_NAME))) {
            baseElement.setAttributeValueNs(namespace, ATTR_NODE_NAME, this.name);
        }
        if (this.description != null && !this.description.isBlank() && !this.description.equals(this.elementType)
                && !this.description.equals(baseElement.getElementType().getTypeName())) {
            baseElement.setAttributeValueNs(namespace, ATTR_NODE_DESCRIPTION, this.description);
        }
    }

    @JsonIgnore
    public void applyEntryExitScripts(BpmnModelInstance modelInstance) {
        ModelElementInstance instance = modelInstance.getModelElementById(this.id);
        if (!(instance instanceof BaseElement baseElement)) return;

        findInput(ENTRY_SCRIPT_INPUT).ifPresent(input -> writeExecutionListenerScript(baseElement, EVENT_START, input.getValue()));
        findInput(EXIT_SCRIPT_INPUT).ifPresent(input -> writeExecutionListenerScript(baseElement, EVENT_END, input.getValue()));
    }

    @JsonIgnore
    public void applyCommonActivityInputs(BpmnModelInstance modelInstance, BpmnComponent elementDefinition) {
        if (elementDefinition == null) return;
        ModelElementInstance instance = modelInstance.getModelElementById(this.id);
        if (!(instance instanceof BaseElement baseElement)) return;

        if (elementDefinition.getInputVariable(ASYNC_INPUT).isPresent()) {
            findInput(ASYNC_INPUT).map(ElementNodeInput::getValue).filter(v -> !v.isBlank())
                    .ifPresent(value -> baseElement.setAttributeValueNs(ACTIVITI_NS, ASYNC_INPUT, value));
        }
        if (elementDefinition.getInputVariable(IS_FOR_COMPENSATION_INPUT).isPresent()) {
            findInput(IS_FOR_COMPENSATION_INPUT).map(ElementNodeInput::getValue).filter(v -> !v.isBlank())
                    .ifPresent(value -> baseElement.setAttributeValue(IS_FOR_COMPENSATION_INPUT, value));
        }
        // Retry Cycle only has an effect when async, so don't render one that silently wouldn't.
        boolean async = findInput(ASYNC_INPUT).map(ElementNodeInput::getValue).filter(v -> !v.isBlank()).map(Boolean::parseBoolean).orElse(false);
        if (async && elementDefinition.getInputVariable(RETRY_CYCLE_INPUT).isPresent()) {
            findInput(RETRY_CYCLE_INPUT).map(ElementNodeInput::getValue).filter(v -> !v.isBlank()).ifPresent(value -> {
                DomElement extensionsDom = getExtensionElements(baseElement).getDomElement();
                boolean rendered = extensionsDom.getChildElements().stream().anyMatch(c -> RETRY_CYCLE_ELEMENT.equals(c.getLocalName()));
                if (!rendered) {
                    DomElement retry = extensionsDom.getDocument().createElement(FOX_NS, RETRY_CYCLE_ELEMENT);
                    retry.setTextContent(value);
                    extensionsDom.appendChild(retry);
                }
            });
        }
    }

    @JsonIgnore
    private void writeExecutionListenerScript(BaseElement baseElement, String event, String scriptBody) {
        if (scriptBody == null || scriptBody.isBlank()) return;

        DomElement extensionsDom = getExtensionElements(baseElement).getDomElement();
        DomDocument doc = extensionsDom.getDocument();

        DomElement listener = doc.createElement(ACTIVITI_NS, EXECUTION_LISTENER_ELEMENT);
        listener.setAttribute(EVENT_ATTR, event);

        DomElement script = doc.createElement(ACTIVITI_NS, SCRIPT_ELEMENT);
        script.setAttribute(SCRIPT_FORMAT_ATTR, SCRIPT_FORMAT_GROOVY);
        script.setTextContent(scriptBody);

        listener.appendChild(script);
        extensionsDom.appendChild(listener);
    }

    // used in reverse rendering for boundary nodes
    @JsonIgnore
    protected static void addInputInReverseRender(List<ElementNodeInput> inputs, String name, String value) {
        if (value == null || value.isBlank()) return;
        if (inputs.stream().anyMatch(i -> name.equals(i.getName()))) return;
        inputs.add(createInputFromAttribute(name, value, true));
    }

    @JsonIgnore
    protected void extractNodeMetadata(BaseElement baseElement, String namespace) {
        if (this.elementType == null) {
            this.elementType = baseElement.getElementType().getTypeName();
        }
        this.id = Optional.ofNullable(extractAttributeValue(baseElement.getDomElement(), namespace, ATTR_NODE_ID)).orElse(baseElement.getId());
        this.name = Optional.ofNullable(extractAttributeValue(baseElement.getDomElement(), namespace, ATTR_NODE_NAME)).orElse(baseElement.getId());
        this.description = Optional.ofNullable(extractAttributeValue(baseElement.getDomElement(), namespace, ATTR_NODE_DESCRIPTION)).orElse(this.elementType);
    }

    @JsonIgnore
    protected void extractMultiInstanceConfig(FlowNode flowNode, String namespace) {
        if (!(flowNode instanceof Activity activity)) return;
        IterationConfig.extractFrom(activity.getLoopCharacteristics(), namespace).ifPresent(config -> this.iterationConfig = config);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        ElementNode that = (ElementNode) o;
        return Objects.equals(id, that.id) &&
                Objects.equals(name, that.name) &&
                Objects.equals(elementType, that.elementType) &&
                Objects.equals(description, that.description) &&
                Objects.equals(connectedTo, that.connectedTo) &&
                Objects.equals(properties, that.properties) &&
                Objects.equals(inputs, that.inputs) &&
                Objects.equals(iterationConfig, that.iterationConfig);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, name, elementType, description, connectedTo, properties, inputs, iterationConfig);
    }

    @JsonIgnore
    public static ElementNode fromFlowNode(FlowNode flowNode, BpmnModelAssets modelAssets, String namespace, BpmnComponentLibrary componentLibrary, BpmnGlobalVariableLibrary globalVariableLibrary) {
        String elementType = ElementNodeTypeRegistry.resolveType(flowNode);
        if (componentLibrary.getComponentByName(elementType).isEmpty()) {
            LOG.warn("No component definition for BPMN element '{}' ({}); keeping it as a read-only placeholder", flowNode.getId(), UnsupportedElementNode.describe(flowNode));
            elementType = UNSUPPORTED_ELEMENT;
        }
        Class<? extends ElementNode> nodeClass = ElementNodeTypeRegistry.getNodeClass(elementType);

        ElementNode elementNode;
        try {
            elementNode = nodeClass.getDeclaredConstructor().newInstance();
        } catch (Exception e) {
            LOG.warn(String.format("No ElementNode class registered for BPMN element type '{%s}' (id='%s')", elementType, flowNode.getId()));
            elementNode = new ElementNode();
        }
        elementNode.elementType = elementType;
        elementNode.reverseRenderModel(flowNode, modelAssets, namespace, componentLibrary, globalVariableLibrary);
        return elementNode;
    }

    @JsonIgnore
    public static ElementNode fromProcess(BpmnModelInstance inputModel, BpmnModelAssets modelAssets, String namespace, BpmnComponentLibrary componentLibrary, BpmnGlobalVariableLibrary globalVariableLibrary) {

        Class<? extends ElementNode> nodeClass = ElementNodeTypeRegistry.getNodeClass(PROCESS_CONFIG);

        ElementNode processConfigNode;
        try {
            processConfigNode = nodeClass.getDeclaredConstructor().newInstance();
        } catch (Exception e) {
            processConfigNode = new ProcessConfigNode();
        }
        processConfigNode.reverseRenderModel(inputModel, modelAssets, namespace, componentLibrary, globalVariableLibrary);
        return processConfigNode;
    }
}
