package org.rj.modelgen.bpmn.intrep.model.rendering.catchevents;

import com.fasterxml.jackson.annotation.JsonIgnore;
import org.camunda.bpm.model.bpmn.BpmnModelInstance;
import org.camunda.bpm.model.bpmn.builder.AbstractFlowNodeBuilder;
import org.camunda.bpm.model.bpmn.instance.*;
import org.rj.modelgen.bpmn.component.BpmnComponent;
import org.rj.modelgen.bpmn.component.BpmnComponentLibrary;
import org.rj.modelgen.bpmn.component.globalvars.library.BpmnGlobalVariableLibrary;
import org.rj.modelgen.bpmn.intrep.model.ElementNode;
import org.rj.modelgen.bpmn.intrep.model.ElementNodeInput;

import java.util.ArrayList;
import java.util.List;

import static org.rj.modelgen.bpmn.generation.BpmnConstants.NodeTypes.MESSAGE_INTERMEDIATE_CATCH_EVENT;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.EventConstants.*;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.ReceiveTaskConstants.AVAILABILITY_ATTR;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.ReceiveTaskConstants.AVAILABILITY_INPUT_NAME;
import static org.rj.modelgen.bpmn.intrep.model.common.BpmnDefinitionElementResolver.resolveOrCreateMessage;
import static org.rj.modelgen.bpmn.intrep.model.common.BpmnDefinitionElementResolver.restoreIdIfAvailable;
import static org.rj.modelgen.bpmn.intrep.model.common.ElementNodeSharedUtils.extractAttributeValue;


public class MessageIntermediateCatchEventNode extends ElementNode {

    public MessageIntermediateCatchEventNode() {
        super();
    }

    public MessageIntermediateCatchEventNode(String id, String name) {
        super(id, name, MESSAGE_INTERMEDIATE_CATCH_EVENT);
    }

    @JsonIgnore
    @Override
    public <B extends AbstractFlowNodeBuilder<B, E>, E extends FlowNode> BpmnModelInstance render(AbstractFlowNodeBuilder<B, E> builder, BpmnComponent elementDefinition, String namespace) {
        var eventBuilder = builder.intermediateCatchEvent(id).name(name);
        var element = eventBuilder.getElement();
        BpmnModelInstance modelInstance = (BpmnModelInstance) element.getModelInstance();

        // Create <messageEventDefinition> and resolve/create the top-level <message> element
        var messageEventDefinition = modelInstance.newInstance(MessageEventDefinition.class);
        if (inputs != null) {
            findInput(MESSAGE_REF).ifPresent(input -> {
                String messageName = input.getValue();
                Message message = resolveOrCreateMessage(modelInstance, messageName);
                messageEventDefinition.setMessage(message);
            });
        }
        findInput(AVAILABILITY_INPUT_NAME).ifPresent(input ->
                messageEventDefinition.setAttributeValueNs(namespace, AVAILABILITY_ATTR, input.getValue()));
        findInput(EVENT_DEFINITION_ID).ifPresent(input -> restoreIdIfAvailable(modelInstance, messageEventDefinition, input.getValue()));
        element.addChildElement(messageEventDefinition);

        configureTaskMetadata(element, namespace);
        return eventBuilder.done();
    }

    @JsonIgnore
    @Override
    protected List<ElementNodeInput> reverseRender(FlowNode flowNode, String namespace, BpmnComponentLibrary componentLibrary, BpmnGlobalVariableLibrary globalVariableLibrary) {
        List<ElementNodeInput> inputs = new ArrayList<>(super.reverseRender(flowNode, namespace, componentLibrary, globalVariableLibrary));
        if (flowNode instanceof IntermediateCatchEvent catchEvent) {
            for (EventDefinition ed : catchEvent.getEventDefinitions()) {
                if (ed instanceof MessageEventDefinition msgDef) {
                    Message msg = msgDef.getMessage();
                    if (msg != null) {
                        addInputInReverseRender(inputs, MESSAGE_REF, msg.getName());
                    }
                    String availability = extractAttributeValue(msgDef.getDomElement(), namespace, AVAILABILITY_ATTR);
                    if (availability != null) {
                        addInputInReverseRender(inputs, AVAILABILITY_INPUT_NAME, availability);
                    }
                    if (msgDef.getId() != null) {
                        addInputInReverseRender(inputs, EVENT_DEFINITION_ID, msgDef.getId());
                    }
                }
            }
        }
        return inputs;
    }
}
