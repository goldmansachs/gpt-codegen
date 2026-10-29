package org.rj.modelgen.bpmn.component.synthetic.types;

import org.junit.jupiter.api.Test;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.bpmn.intrep.model.ElementNode;
import org.rj.modelgen.bpmn.intrep.model.ElementNodeInput;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.NodeTypes.PROCESS_CONFIG;

class BpmnSyntheticTerminateWorkflowNodeTest {

    private static BpmnIntermediateModel modelWithProcessConfig() {
        BpmnIntermediateModel model = new BpmnIntermediateModel();
        ElementNode processConfig = new ElementNode("com.example.test.process", "Test Process", PROCESS_CONFIG);
        model.setNodes(new ArrayList<>(List.of(processConfig)));
        return model;
    }

    @Test
    void injectsTheActionUnderTheRealDlInputNameNotTheXmlElementName() {
        BpmnIntermediateModel model = modelWithProcessConfig();

        BpmnSyntheticTerminateWorkflowNode.addTerminateWorkflowSubprocess(model);

        ElementNode processConfig = model.getNodes().get(0);
        List<ElementNodeInput> actionInputs = processConfig.findAllInputs("action");
        assertEquals(1, actionInputs.size(), "the injected action must be named 'action' (the real DL input name), not 'workflowActionDetails' (only the rendered XML element name)");
        assertTrue(processConfig.findAllInputs("workflowActionDetails").isEmpty());
    }

    @Test
    void doesNotInjectADuplicateActionOnASecondCall() {
        BpmnIntermediateModel model = modelWithProcessConfig();

        BpmnSyntheticTerminateWorkflowNode.addTerminateWorkflowSubprocess(model);
        BpmnSyntheticTerminateWorkflowNode.addTerminateWorkflowSubprocess(model);

        ElementNode processConfig = model.getNodes().get(0);
        assertEquals(1, processConfig.findAllInputs("action").size(),
                "the existing-action dedup check must look up the action by its real DL input name to actually find it");
        assertEquals(1, model.getSubModels().size());
    }

    @Test
    void writesActionPropertiesUnderTheirRealDlNamesNotTheirXmlAliases() {
        BpmnIntermediateModel model = modelWithProcessConfig();

        BpmnSyntheticTerminateWorkflowNode.addTerminateWorkflowSubprocess(model);

        ElementNode processConfig = model.getNodes().get(0);
        ElementNodeInput action = processConfig.findAllInputs("action").get(0);
        assertEquals("SEND_MESSAGE", action.findPropertyValueOrDefault("actionType", ""),
                "actionType is the real DL name; \"action\" is only its XML attribute alias");
        assertEquals("Terminate Process", action.findPropertyValueOrDefault("actionName", ""),
                "actionName is the real DL name; \"displayName\" is only its XML attribute alias");
    }

    @Test
    void doesNotInjectADuplicateActionWhenAnEquivalentOneAlreadyExistsUnderItsRealDlNames() {
        BpmnIntermediateModel model = modelWithProcessConfig();
        ElementNode processConfig = model.getNodes().get(0);

        ElementNodeInput existingAction = new ElementNodeInput();
        existingAction.setName("action");
        ElementNodeInput actionType = new ElementNodeInput();
        actionType.setName("actionType");
        actionType.setValue("SEND_MESSAGE");
        ElementNodeInput messageRef = new ElementNodeInput();
        messageRef.setName("messageRef");
        messageRef.setValue("terminate");
        existingAction.setProperties(List.of(actionType, messageRef));
        processConfig.setInputs(new ArrayList<>(List.of(existingAction)));

        BpmnSyntheticTerminateWorkflowNode.addTerminateWorkflowSubprocess(model);

        assertEquals(1, processConfig.findAllInputs("action").size(),
                "the dedup check must recognize an equivalent action keyed by its real DL property names, not just one it injected itself");
    }
}
