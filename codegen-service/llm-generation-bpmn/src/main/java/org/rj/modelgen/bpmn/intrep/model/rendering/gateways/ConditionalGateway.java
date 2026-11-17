package org.rj.modelgen.bpmn.intrep.model.rendering.gateways;

import com.fasterxml.jackson.annotation.JsonIgnore;
import org.camunda.bpm.model.bpmn.builder.AbstractFlowNodeBuilder;
import org.camunda.bpm.model.bpmn.impl.BpmnModelConstants;
import org.camunda.bpm.model.bpmn.instance.ConditionExpression;
import org.camunda.bpm.model.bpmn.instance.FlowNode;
import org.camunda.bpm.model.bpmn.instance.SequenceFlow;
import org.rj.modelgen.bpmn.intrep.model.ElementConnection;
import org.rj.modelgen.bpmn.intrep.model.ElementNode;
import org.rj.modelgen.bpmn.intrep.model.ElementNodeInput;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import static org.rj.modelgen.bpmn.generation.BpmnConstants.GatewayConstants.*;

public interface ConditionalGateway {
    String SEQUENCE_FLOW_ID = "sequenceFlowId";

    /** One per condition input, so two conditions targeting the same node stay distinct. */
    record GatewayCondition(String targetNodeId, String expression) {
    }

    @JsonIgnore
    String getDefaultTargetNodeId();

    @JsonIgnore
    List<GatewayCondition> getConditions();

    @JsonIgnore
    <B extends AbstractFlowNodeBuilder<B, E>, E extends FlowNode> void renderConditionalConnections(
            AbstractFlowNodeBuilder<B, E> builder,
            ElementConnection connection,
            String connectionId,
            B outboundConnection
    );

    /** The condition for a connection, matched by sequence flow id when the condition carries one, else by target unless that id belongs to another branch. */
    @JsonIgnore
    static String conditionFor(ElementNode gateway, ElementConnection connection) {
        String byTarget = null;
        for (ElementNodeInput condition : gateway.findAllInputs(CONDITIONS)) {
            String flowId = condition.findPropertyValueOrDefault(SEQUENCE_FLOW_ID, null);
            String target = condition.findPropertyValueOrDefault(TARGET_NODE_ID, null);
            String expression = condition.findPropertyValueOrDefault(CONDITION_EXPRESSION, null);
            if (expression == null) continue;
            if (flowId != null && flowId.equals(connection.getSequenceFlowId())) return expression;
            if (byTarget == null && target != null && target.equals(connection.getTargetNode()) && !belongsToAnotherBranch(gateway, connection, flowId)) {
                byTarget = expression;
            }
        }
        return byTarget == null ? "" : byTarget;
    }

    @JsonIgnore
    private static boolean belongsToAnotherBranch(ElementNode gateway, ElementConnection connection, String flowId) {
        return flowId != null && gateway.getConnectedTo() != null
                && gateway.getConnectedTo().stream().anyMatch(other -> other != connection && flowId.equals(other.getSequenceFlowId()));
    }

    /** Default flows and other flows without a condition get no conditionExpression element. */
    @JsonIgnore
    static <B extends AbstractFlowNodeBuilder<B, E>, E extends FlowNode> void applyCondition(B outboundConnection, ElementConnection connection, String connectionId, String expression) {
        if (expression == null || expression.isBlank()) return;
        outboundConnection.condition(connection.getDescription(), expression);
        SequenceFlow flow = outboundConnection.done().getModelElementById(connectionId);
        if (flow != null && flow.getConditionExpression() != null) {
            var condition = flow.getConditionExpression().getDomElement();
            String prefix = Optional.ofNullable(condition.lookupPrefix(BpmnModelConstants.BPMN20_NS)).orElse("bpmn");
            condition.setAttribute(BpmnModelConstants.XSI_NS, "type", prefix + ":tFormalExpression");
        }
    }

    @JsonIgnore
    static List<ElementNodeInput> reverseRenderConditionalInputs(FlowNode flowNode) {
        List<ElementNodeInput> inputs = new ArrayList<>();

        String defaultAttrValue = flowNode.getDomElement().getAttribute(DEFAULT);
        String defaultTargetNodeId = null;
        if (defaultAttrValue != null) {
            for (SequenceFlow sf : flowNode.getOutgoing()) {
                if (defaultAttrValue.equals(sf.getId())) {
                    defaultTargetNodeId = sf.getTarget().getId();
                    break;
                }
            }
        }

        if (defaultTargetNodeId != null) {
            inputs.add(ElementNodeInput.createConstant(DEFAULT, defaultTargetNodeId));
        }

        // 'conditions' input for each outgoing sequence flow; the flow id is only needed when two flows share a target
        Map<String, Long> flowsPerTarget = flowNode.getOutgoing().stream()
                .collect(Collectors.groupingBy(sf -> sf.getTarget().getId(), Collectors.counting()));
        for (SequenceFlow sf : flowNode.getOutgoing()) {
            String targetId = sf.getTarget().getId();
            String conditionExpr = "";
            ConditionExpression ce = sf.getConditionExpression();
            if (ce != null) {
                conditionExpr = ce.getRawTextContent() != null ? ce.getRawTextContent() : "";
            }
            ElementNodeInput targetNodeIdProp = ElementNodeInput.createInputFromAttribute(TARGET_NODE_ID, targetId, true);
            ElementNodeInput conditionExprProp = ElementNodeInput.createExpression(CONDITION_EXPRESSION, conditionExpr);

            ElementNodeInput conditionInput = new ElementNodeInput();
            conditionInput.setName(CONDITIONS);
            conditionInput.setProperties(flowsPerTarget.get(targetId) > 1
                    ? List.of(targetNodeIdProp, conditionExprProp, ElementNodeInput.createConstant(SEQUENCE_FLOW_ID, sf.getId()))
                    : List.of(targetNodeIdProp, conditionExprProp));
            inputs.add(conditionInput);
        }

        return inputs;
    }
}
