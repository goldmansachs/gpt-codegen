package org.rj.modelgen.bpmn.intrep.model.rendering;

import com.fasterxml.jackson.annotation.JsonIgnore;
import org.camunda.bpm.model.bpmn.BpmnModelInstance;
import org.camunda.bpm.model.bpmn.builder.AbstractFlowNodeBuilder;
import org.camunda.bpm.model.bpmn.instance.BoundaryEvent;
import org.camunda.bpm.model.bpmn.instance.EndEvent;
import org.camunda.bpm.model.bpmn.instance.EventDefinition;
import org.camunda.bpm.model.bpmn.instance.FlowNode;
import org.camunda.bpm.model.bpmn.instance.IntermediateCatchEvent;
import org.camunda.bpm.model.bpmn.instance.IntermediateThrowEvent;
import org.camunda.bpm.model.bpmn.instance.StartEvent;
import org.rj.modelgen.bpmn.component.BpmnComponent;
import org.rj.modelgen.bpmn.component.BpmnComponentLibrary;
import org.rj.modelgen.bpmn.component.globalvars.library.BpmnGlobalVariableLibrary;
import org.rj.modelgen.bpmn.intrep.model.ElementNode;
import org.rj.modelgen.bpmn.intrep.model.assets.BpmnModelAssets;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.stream.Collectors;
import java.util.ArrayList;

import static org.rj.modelgen.bpmn.generation.BpmnConstants.NodeTypes.UNSUPPORTED_ELEMENT;

/**
 * Read-only stand-in for a source element the component library has no definition for (e.g. link, signal and escalation
 * events, or a blank task). It keeps the graph connected for the LLM; it carries no inputs and isn't rendered itself - the
 * original element is restored from the reverse render snapshot (see UnsupportedElementRestorer).
 */
public class UnsupportedElementNode extends ElementNode {
    public static final String BPMN_TYPE_PROPERTY = "bpmnType";
    public static final String READ_ONLY_PROPERTY = "readOnly";

    public UnsupportedElementNode() {
        super();
    }

    public UnsupportedElementNode(String id, String name) {
        super(id, name, UNSUPPORTED_ELEMENT);
    }

    /** The BPMN element name, with the event definition kinds for events (e.g. "intermediateCatchEvent (linkEventDefinition)"). */
    @JsonIgnore
    public static String describe(FlowNode flowNode) {
        String type = flowNode.getElementType().getTypeName();
        Collection<EventDefinition> definitions = eventDefinitions(flowNode);
        if (definitions.isEmpty()) return type;
        return type + " (" + definitions.stream().map(d -> d.getElementType().getTypeName()).collect(Collectors.joining(", ")) + ")";
    }

    private static Collection<EventDefinition> eventDefinitions(FlowNode flowNode) {
        if (flowNode instanceof IntermediateCatchEvent e) return e.getEventDefinitions();
        if (flowNode instanceof IntermediateThrowEvent e) return e.getEventDefinitions();
        if (flowNode instanceof StartEvent e) return e.getEventDefinitions();
        if (flowNode instanceof EndEvent e) return e.getEventDefinitions();
        if (flowNode instanceof BoundaryEvent e) return e.getEventDefinitions();
        return List.of();
    }

    @Override
    public void reverseRenderModel(FlowNode flowNode, BpmnModelAssets modelAssets, String namespace, BpmnComponentLibrary componentLibrary, BpmnGlobalVariableLibrary globalVariableLibrary) {
        extractNodeMetadata(flowNode, namespace);
        extractConnections(flowNode, namespace);
        String bpmnType = describe(flowNode);
        setDescription("Unsupported BPMN element (" + bpmnType + "); read-only, it cannot be edited or created");
        setInputs(new ArrayList<>());
        LinkedHashMap<String, Object> properties = new LinkedHashMap<>();
        properties.put(BPMN_TYPE_PROPERTY, bpmnType);
        properties.put(READ_ONLY_PROPERTY, true);
        setProperties(properties);
    }

    // Only a stand-in so the sequence flows can attach; the original element replaces it after rendering.
    @JsonIgnore
    @Override
    public <B extends AbstractFlowNodeBuilder<B, E>, E extends FlowNode> BpmnModelInstance render(AbstractFlowNodeBuilder<B, E> builder, BpmnComponent elementDefinition, String namespace) {
        return builder.manualTask(id).name(name).done();
    }
}
