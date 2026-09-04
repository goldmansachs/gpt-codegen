package org.rj.modelgen.bpmn.intrep.model.rendering;

import org.camunda.bpm.model.bpmn.Bpmn;
import org.camunda.bpm.model.bpmn.BpmnModelInstance;
import org.junit.jupiter.api.Test;
import org.rj.modelgen.bpmn.component.BpmnComponentLibrary;
import org.rj.modelgen.bpmn.component.globalvars.library.BpmnGlobalVariableLibrary;
import org.rj.modelgen.bpmn.generation.render.BasicBpmnModelGenerator;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.bpmn.intrep.model.BpmnReverseRenderer;
import org.rj.modelgen.bpmn.intrep.model.ElementNode;
import org.rj.modelgen.bpmn.intrep.model.ElementNodeInput;
import org.rj.modelgen.bpmn.intrep.model.assets.BpmnModelAssets;
import org.rj.modelgen.llm.util.Util;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.NodeTypes.PROCESS_CONFIG;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.ProcessConfigConstants.PROCESS_ID;

class ProcessConfigNodeReverseRenderTest {

    private static final String INTERMEDIATE_MODEL = """
            {
              "nodes": [
                {
                  "id": "com.gs.eng.wf.demo",
                  "name": "Demo Process Configuration",
                  "elementType": "processConfig",
                  "description": "Configuration for the demo process",
                  "connectedTo": [],
                  "inputs": [
                    { "name": "processId", "value": "com.gs.eng.wf.demo", "variableSource": "CONSTANT", "isProvided": true },
                    { "name": "processName", "value": "Demo Process", "variableSource": "CONSTANT", "isProvided": true },
                    { "name": "processDescription", "value": "A demo process", "variableSource": "CONSTANT", "isProvided": true }
                  ]
                },
                {
                  "id": "startProcess", "name": "Start", "elementType": "startEvent", "description": "Start",
                  "connectedTo": [ { "targetNode": "endProcess" } ], "inputs": []
                },
                {
                  "id": "endProcess", "name": "End", "elementType": "endEvent", "description": "End",
                  "connectedTo": [], "inputs": []
                }
              ]
            }
            """;

    private static final String BPMN_WITHOUT_PROCESS_ID_ATTRIBUTE = """
            <?xml version="1.0" encoding="UTF-8"?>
            <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL" id="definitions_1"
                         targetNamespace="http://www.omg.org/spec/BPMN/20100524/MODEL">
              <process id="com.gs.eng.wf.legacy" name="Legacy Process" isExecutable="true">
                <startEvent id="startProcess" name="Start">
                  <outgoing>seq-0</outgoing>
                </startEvent>
                <sequenceFlow id="seq-0" sourceRef="startProcess" targetRef="endProcess"/>
                <endEvent id="endProcess" name="End">
                  <incoming>seq-0</incoming>
                </endEvent>
              </process>
            </definitions>
            """;

    @Test
    void reverseRenderEmitsASingleProcessIdInput() {
        final var model = Util.deserializeOrThrow(INTERMEDIATE_MODEL, BpmnIntermediateModel.class);
        final var rendered = new BasicBpmnModelGenerator().generateModel(model)
                .orElseThrow(err -> new IllegalStateException("Failed to render model: " + err));

        final var processIdInputs = processIdInputsOf(reverseRender(rendered));

        assertEquals(1, processIdInputs.size(), "processConfig must not carry a duplicated processId input");
        assertEquals("com.gs.eng.wf.demo", processIdInputs.get(0).getValue());
    }

    @Test
    void reverseRenderFallsBackToTheProcessElementIdWhenNoProcessIdAttributeIsPresent() {
        final var model = Bpmn.readModelFromStream(new ByteArrayInputStream(BPMN_WITHOUT_PROCESS_ID_ATTRIBUTE.getBytes(StandardCharsets.UTF_8)));

        final var processIdInputs = processIdInputsOf(reverseRender(model));

        assertEquals(1, processIdInputs.size());
        assertEquals("com.gs.eng.wf.legacy", processIdInputs.get(0).getValue());
    }

    private static BpmnIntermediateModel reverseRender(BpmnModelInstance model) {
        return new BpmnReverseRenderer(model, new BpmnModelAssets(), BpmnComponentLibrary.defaultLibrary(),
                BpmnGlobalVariableLibrary.defaultLibrary()).generateBpmnIntermediateModel();
    }

    private static List<ElementNodeInput> processIdInputsOf(BpmnIntermediateModel model) {
        return model.getNodes().stream()
                .filter(node -> PROCESS_CONFIG.equals(node.getElementType()))
                .findFirst()
                .map(ElementNode::getInputs)
                .orElseThrow(() -> new IllegalStateException("No processConfig node in reverse-rendered model"))
                .stream()
                .filter(input -> PROCESS_ID.equals(input.getName()))
                .toList();
    }
}
