package org.rj.modelgen.bpmn.intrep.model.rendering.startevents;

import com.fasterxml.jackson.annotation.JsonIgnore;
import org.camunda.bpm.model.bpmn.BpmnModelInstance;
import org.camunda.bpm.model.bpmn.builder.AbstractFlowNodeBuilder;
import org.camunda.bpm.model.bpmn.builder.StartEventBuilder;
import org.camunda.bpm.model.bpmn.instance.ErrorEventDefinition;
import org.camunda.bpm.model.bpmn.instance.EventDefinition;
import org.camunda.bpm.model.bpmn.instance.FlowNode;
import org.camunda.bpm.model.bpmn.instance.StartEvent;
import org.rj.modelgen.bpmn.component.BpmnComponent;
import org.rj.modelgen.bpmn.component.BpmnComponentLibrary;
import org.rj.modelgen.bpmn.component.globalvars.library.BpmnGlobalVariableLibrary;
import org.rj.modelgen.bpmn.intrep.model.ElementNode;
import org.rj.modelgen.bpmn.intrep.model.ElementNodeInput;
import org.rj.modelgen.bpmn.intrep.model.NodeOrigin;

import java.util.ArrayList;
import java.util.List;

import static org.rj.modelgen.bpmn.generation.BpmnConstants.NodeTypes.ERROR_START_EVENT;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.EventConstants.*;
import static org.rj.modelgen.bpmn.intrep.model.common.BpmnDefinitionElementResolver.addCaughtErrorVariableInputs;
import static org.rj.modelgen.bpmn.intrep.model.common.BpmnDefinitionElementResolver.applyCaughtErrorVariables;
import static org.rj.modelgen.bpmn.intrep.model.common.BpmnDefinitionElementResolver.errorCodeOf;
import static org.rj.modelgen.bpmn.intrep.model.common.BpmnDefinitionElementResolver.resolveOrCreateError;

public class ErrorStartEventNode extends ElementNode {

    public ErrorStartEventNode() {
        super();
    }

    public ErrorStartEventNode(String id, String name) {
        super(id, name, ERROR_START_EVENT);
    }

    @JsonIgnore
    @Override
    public <B extends AbstractFlowNodeBuilder<B, E>, E extends FlowNode> BpmnModelInstance render(AbstractFlowNodeBuilder<B, E> builder, BpmnComponent elementDefinition, String namespace) {
        FlowNode element = builder.getElement();
        var modelInstance = (BpmnModelInstance) element.getModelInstance();

        // Error start events are always interrupting
        if (element instanceof StartEvent startEvent) {
            startEvent.setInterrupting(true);
        }

        var errorEventDefinition = modelInstance.newInstance(ErrorEventDefinition.class);
        resolveErrorInto(errorEventDefinition, modelInstance);
        element.addChildElement(errorEventDefinition);

        configureTaskMetadata(element, namespace);
        return builder.done();
    }

    @JsonIgnore
    @Override
    public void configureEventSubProcessStart(StartEventBuilder builder, BpmnModelInstance modelInstance) {
        var errorDef = modelInstance.newInstance(ErrorEventDefinition.class);
        resolveErrorInto(errorDef, modelInstance);
        builder.getElement().addChildElement(errorDef);
    }

    private void resolveErrorInto(ErrorEventDefinition errorEventDefinition, BpmnModelInstance modelInstance) {
        findInput(ERROR_REF).map(ElementNodeInput::getValue).filter(code -> !code.isBlank())
                .ifPresent(code -> errorEventDefinition.setError(resolveOrCreateError(modelInstance, code)));
        applyCaughtErrorVariables(errorEventDefinition, findInput(ERROR_CODE_VARIABLE), findInput(ERROR_MESSAGE_VARIABLE), getOrigin() == NodeOrigin.EXISTING);
    }

    @JsonIgnore
    @Override
    protected List<ElementNodeInput> reverseRender(FlowNode flowNode, String namespace, BpmnComponentLibrary componentLibrary, BpmnGlobalVariableLibrary globalVariableLibrary) {
        List<ElementNodeInput> inputs = new ArrayList<>(super.reverseRender(flowNode, namespace, componentLibrary, globalVariableLibrary));
        if (flowNode instanceof StartEvent startEvent) {
            for (EventDefinition ed : startEvent.getEventDefinitions()) {
                if (ed instanceof ErrorEventDefinition errorDefinition) {
                    addInputInReverseRender(inputs, ERROR_REF, errorCodeOf(errorDefinition));
                    addCaughtErrorVariableInputs(errorDefinition, inputs);
                }
            }
        }
        return inputs;
    }
}
