package org.rj.modelgen.bpmn.models.generation.validation;

import org.junit.jupiter.api.Test;
import org.rj.modelgen.bpmn.component.BpmnComponent;
import org.rj.modelgen.bpmn.component.BpmnComponentLibrary;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.bpmn.intrep.model.ElementConnection;
import org.rj.modelgen.bpmn.intrep.model.ElementNode;
import org.rj.modelgen.bpmn.intrep.model.ElementNodeInput;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

// Which predecessor ran depends on the branch taken, so a conflicting same-named output can't be picked by order.
class GeneratedOutputScopeTest {

    private static final String ELEMENT_TYPE = "task";

    private static BpmnComponentLibrary libraryWithOutput(String name, String resolveValue) {
        BpmnComponent.Variable output = new BpmnComponent.Variable(name, "desc");
        output.setResolveValue(resolveValue);
        BpmnComponent component = new BpmnComponent();
        component.setName(ELEMENT_TYPE);
        component.setGeneratedOutputs(List.of(output));
        return new BpmnComponentLibrary(List.of(component));
    }

    private static ElementNode producer(String id, String target, String outputVariable) {
        ElementNode node = new ElementNode(id, id, ELEMENT_TYPE);
        ElementConnection connection = new ElementConnection();
        connection.setTargetNode(target);
        node.setConnectedTo(List.of(connection));
        if (outputVariable != null) {
            ElementNodeInput input = new ElementNodeInput();
            input.setName("outputVariable");
            input.setValue(outputVariable);
            node.setInputs(List.of(input));
        }
        return node;
    }

    @Test
    void dropsAnOutputNameWhenTwoPredecessorsResolveItDifferently() {
        BpmnComponentLibrary library = libraryWithOutput("result", "${outputVariable}.field");
        BpmnIntermediateModel model = new BpmnIntermediateModel();
        model.setNodes(List.of(
                producer("A", "Target", "resultA"),
                producer("B", "Target", "resultB"),
                new ElementNode("Target", "Target", ELEMENT_TYPE)));

        GeneratedOutputScope scope = GeneratedOutputScope.of(model, library);

        assertTrue(scope.availableTo("Target", "entryScript").isEmpty(),
                "a conflicting output name must not be offered as available, since it isn't reliably either value");
    }

    @Test
    void keepsAnOutputNameWhenTwoPredecessorsAgree() {
        BpmnComponentLibrary library = libraryWithOutput("result", "fixedPath");
        BpmnIntermediateModel model = new BpmnIntermediateModel();
        model.setNodes(List.of(
                producer("A", "Target", null),
                producer("B", "Target", null),
                new ElementNode("Target", "Target", ELEMENT_TYPE)));

        GeneratedOutputScope scope = GeneratedOutputScope.of(model, library);

        assertEquals("fixedPath", scope.availableTo("Target", "entryScript").get("result"));
    }

    @Test
    void aThirdPredecessorCannotResurrectAnAlreadyDroppedName() {
        BpmnComponentLibrary library = libraryWithOutput("result", "${outputVariable}.field");
        BpmnIntermediateModel model = new BpmnIntermediateModel();
        model.setNodes(List.of(
                producer("A", "Target", "resultA"),
                producer("B", "Target", "resultB"),
                producer("C", "Target", "resultA"),
                new ElementNode("Target", "Target", ELEMENT_TYPE)));

        GeneratedOutputScope scope = GeneratedOutputScope.of(model, library);

        assertFalse(scope.availableTo("Target", "entryScript").containsKey("result"));
    }

    @Test
    void aProducersOutputVariableIsReadableByNameInItsOwnOutputScriptAndTheNextNode() {
        BpmnComponent component = new BpmnComponent();
        component.setName(ELEMENT_TYPE);
        component.setRequiredInputs(List.of(new BpmnComponent.InputVariable("outputVariable", "desc")));
        BpmnComponentLibrary library = new BpmnComponentLibrary(List.of(component));
        BpmnIntermediateModel model = new BpmnIntermediateModel();
        model.setNodes(List.of(
                producer("A", "Target", "result"),
                producer("B", "Target2", null),
                new ElementNode("Target", "Target", ELEMENT_TYPE),
                new ElementNode("Target2", "Target2", ELEMENT_TYPE)));

        GeneratedOutputScope scope = GeneratedOutputScope.of(model, library);

        assertEquals("result", scope.availableTo("Target", "entryScript").get("result"));
        assertEquals("response", scope.availableTo("Target2", "entryScript").get("response"));
        assertEquals("result.entity", scope.readResolver("A", "outputScript").resolve("result.entity"));
        assertEquals("payload.other", scope.readResolver("A", "outputScript").resolve("other"));
        assertFalse(scope.availableTo("A", "entryScript").containsKey("result"));
    }

    @Test
    void aProducersOwnOutputScriptReadsItsVariablePlainWithoutRewritingOtherReads() {
        BpmnComponent component = new BpmnComponent();
        component.setName(ELEMENT_TYPE);
        component.setRequiredInputs(List.of(new BpmnComponent.InputVariable("outputVariable", "desc")));
        BpmnComponentLibrary library = new BpmnComponentLibrary(List.of(component));
        BpmnIntermediateModel model = new BpmnIntermediateModel();
        model.setNodes(List.of(producer("A", "Target", "result"), new ElementNode("Target", "Target", ELEMENT_TYPE)));

        GeneratedOutputScope scope = GeneratedOutputScope.of(model, library);

        assertFalse(scope.availableTo("A", "outputScript").containsKey("result"));
        assertFalse(scope.mappableTo("Target", "entryScript").containsKey("result"));
    }

    @Test
    void aPayloadStyleReadOfTheProducersOwnVariableBecomesAPlainRead() {
        BpmnComponent component = new BpmnComponent();
        component.setName(ELEMENT_TYPE);
        component.setRequiredInputs(List.of(new BpmnComponent.InputVariable("outputVariable", "desc")));
        BpmnComponentLibrary library = new BpmnComponentLibrary(List.of(component));
        BpmnIntermediateModel model = new BpmnIntermediateModel();
        model.setNodes(List.of(producer("A", "Target", "serviceResponse"), new ElementNode("Target", "Target", ELEMENT_TYPE)));

        GeneratedOutputScope scope = GeneratedOutputScope.of(model, library);

        assertEquals("def r = serviceResponse; def c = serviceResponse.statusLine.statusCode; payload.other = serviceResponse.entity;",
                scope.plainOwnVariableReads("A", "outputScript",
                        "def r = payload.serviceResponse; def c = payload.serviceResponse.statusLine.statusCode; payload.other = payload.serviceResponse.entity;"));
        assertEquals("payload.serviceResponse = 1; payload.serviceResponse.a = 2; payload.serviceResponseX = 3;",
                scope.plainOwnVariableReads("A", "outputScript", "payload.serviceResponse = 1; payload.serviceResponse.a = 2; payload.serviceResponseX = 3;"));
        assertEquals("def r = payload.serviceResponse;", scope.plainOwnVariableReads("A", "exitScript", "def r = payload.serviceResponse;"));
    }
}
