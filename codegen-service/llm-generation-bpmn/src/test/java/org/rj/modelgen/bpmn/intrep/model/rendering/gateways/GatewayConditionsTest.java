package org.rj.modelgen.bpmn.intrep.model.rendering.gateways;

import org.junit.jupiter.api.Test;
import org.rj.modelgen.bpmn.intrep.model.ElementConnection;
import org.rj.modelgen.bpmn.intrep.model.ElementNodeInput;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.GatewayConstants.CONDITIONS;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.GatewayConstants.CONDITION_EXPRESSION;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.GatewayConstants.TARGET_NODE_ID;
import static org.rj.modelgen.bpmn.intrep.model.rendering.gateways.ConditionalGateway.SEQUENCE_FLOW_ID;
import static org.rj.modelgen.bpmn.intrep.model.rendering.gateways.ConditionalGateway.conditionFor;

class GatewayConditionsTest {

    private static ElementNodeInput condition(String targetNodeId, String expression) {
        ElementNodeInput targetProp = new ElementNodeInput();
        targetProp.setName(TARGET_NODE_ID);
        targetProp.setValue(targetNodeId);

        ElementNodeInput exprProp = new ElementNodeInput();
        exprProp.setName(CONDITION_EXPRESSION);
        exprProp.setValue(expression);

        ElementNodeInput condition = new ElementNodeInput();
        condition.setName(CONDITIONS);
        condition.setProperties(List.of(targetProp, exprProp));
        return condition;
    }

    @Test
    void exclusiveGatewayKeepsBothConditionsWhenTwoFlowsShareATarget() {
        ExclusiveGatewayNode gateway = new ExclusiveGatewayNode("Gateway_1", "Gateway");
        gateway.setInputs(List.of(condition("Same", "${payload.a}"), condition("Same", "${payload.b}")));

        List<ConditionalGateway.GatewayCondition> conditions = gateway.getConditions();

        assertEquals(2, conditions.size(), "two conditions targeting the same node must both be kept, not collapsed into one");
    }

    @Test
    void inclusiveGatewayKeepsBothConditionsWhenTwoFlowsShareATarget() {
        InclusiveGatewayNode gateway = new InclusiveGatewayNode("Gateway_1", "Gateway");
        gateway.setInputs(List.of(condition("Same", "${payload.a}"), condition("Same", "${payload.b}")));

        List<ConditionalGateway.GatewayCondition> conditions = gateway.getConditions();

        assertEquals(2, conditions.size(), "two conditions targeting the same node must both be kept, not collapsed into one");
    }

    private static ElementNodeInput condition(String targetNodeId, String expression, String sequenceFlowId) {
        ElementNodeInput withoutFlow = condition(targetNodeId, expression);
        ElementNodeInput flow = new ElementNodeInput();
        flow.setName(SEQUENCE_FLOW_ID);
        flow.setValue(sequenceFlowId);
        withoutFlow.setProperties(List.of(withoutFlow.getProperties().get(0), withoutFlow.getProperties().get(1), flow));
        return withoutFlow;
    }

    private static ElementConnection connection(String target, String sequenceFlowId) {
        ElementConnection connection = new ElementConnection(target, null);
        connection.setSequenceFlowId(sequenceFlowId);
        return connection;
    }

    private static ExclusiveGatewayNode gateway(List<ElementNodeInput> conditions, ElementConnection... connections) {
        ExclusiveGatewayNode gateway = new ExclusiveGatewayNode("Gateway_1", "Gateway");
        gateway.setInputs(conditions);
        gateway.setConnectedTo(List.of(connections));
        return gateway;
    }

    @Test
    void eachBranchToASharedTargetGetsItsOwnConditionByFlowId() {
        ElementConnection first = connection("Same", "Flow_a");
        ElementConnection second = connection("Same", "Flow_b");
        var gateway = gateway(List.of(condition("Same", "${payload.a}", "Flow_a"), condition("Same", "${payload.b}", "Flow_b")), first, second);

        assertEquals("${payload.a}", conditionFor(gateway, first));
        assertEquals("${payload.b}", conditionFor(gateway, second));
    }

    @Test
    void theSurvivingBranchKeepsItsConditionWhenItInheritedTheDeletedBranchsFlowId() {
        // The first of two same-target branches was deleted; restoring ids hands the survivor the first original id.
        ElementConnection survivor = connection("Same", "Flow_a");
        var gateway = gateway(List.of(condition("Same", "${payload.b}", "Flow_b")), survivor);

        assertEquals("${payload.b}", conditionFor(gateway, survivor), "the only condition for this target belongs to the only branch to it");
    }

    @Test
    void aConditionIsNotAppliedToADifferentBranchThatSharesItsTarget() {
        ElementConnection owner = connection("Same", "Flow_a");
        ElementConnection other = connection("Same", "Flow_b");
        var gateway = gateway(List.of(condition("Same", "${payload.a}", "Flow_a")), owner, other);

        assertEquals("${payload.a}", conditionFor(gateway, owner));
        assertEquals("", conditionFor(gateway, other), "Flow_a's condition must not be copied onto the other branch");
    }
}
