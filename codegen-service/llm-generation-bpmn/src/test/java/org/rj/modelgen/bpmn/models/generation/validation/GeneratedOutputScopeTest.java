package org.rj.modelgen.bpmn.models.generation.validation;

import org.junit.jupiter.api.Test;
import org.rj.modelgen.bpmn.component.BpmnComponent;
import org.rj.modelgen.bpmn.component.BpmnComponentLibrary;
import org.rj.modelgen.bpmn.intrep.model.BoundaryEventAttachment;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.bpmn.intrep.model.ElementConnection;
import org.rj.modelgen.bpmn.intrep.model.ElementNode;
import org.rj.modelgen.bpmn.intrep.model.ElementNodeInput;

import java.util.List;
import java.util.Set;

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

    private static BpmnComponent errorBoundaryEvent() {
        return BpmnComponentLibrary.defaultLibrary().getComponentByName("errorBoundaryEvent").orElseThrow();
    }

    @Test
    void anOutputNamedByAnInputOfTheProducerResolvesToTheNameTheProducerSet() {
        final List<ElementNodeInput> inputs = List.of(ElementNodeInput.createInputFromAttribute("errorCodeVariable", "failureCode", true));

        assertEquals("failureCode", GeneratedOutputScope.resolveForProducer("${errorCodeVariable}", inputs, errorBoundaryEvent()));
    }

    @Test
    void anOutputNamedByAnInputTheProducerLeavesUnsetResolvesToTheDefaultOfTheLibrary() {
        assertEquals("errorCode", GeneratedOutputScope.resolveForProducer("${errorCodeVariable}", null, errorBoundaryEvent()));
        assertEquals("response.statusLine.statusCode", GeneratedOutputScope.resolveForProducer("${outputVariable}.statusLine.statusCode", null, null));
    }

    @Test
    void theErrorVariableOfAnAttachedBoundaryEventIsOfferedToTheNodeAfterItUnderTheNameTheEventSet() {
        final ElementNode task = new ElementNode("Task", "Task", ELEMENT_TYPE);
        final BoundaryEventAttachment event = new BoundaryEventAttachment();
        event.setId("Guard");
        event.setEventType("errorBoundaryEvent");
        event.setInputs(List.of(ElementNodeInput.createInputFromAttribute("errorCodeVariable", "failureCode", true)));
        event.setConnectedTo(List.of(new ElementConnection("Handler", null)));
        task.setEvents(List.of(event));
        final BpmnIntermediateModel model = new BpmnIntermediateModel();
        model.setNodes(List.of(task, new ElementNode("Handler", "Handler", ELEMENT_TYPE)));

        final var offered = GeneratedOutputScope.of(model, BpmnComponentLibrary.defaultLibrary()).availableTo("Handler", "entryScript");

        assertEquals("failureCode", offered.get("errorCode"));
        assertEquals("errorMessage", offered.get("errorMessage"));
    }

    @Test
    void aPersistentOutputIsOfferedToEveryNodeAfterTheEvent() {
        final ElementNode task = new ElementNode("Task", "Task", ELEMENT_TYPE);
        final BoundaryEventAttachment event = new BoundaryEventAttachment();
        event.setId("Guard");
        event.setEventType("errorBoundaryEvent");
        event.setConnectedTo(List.of(new ElementConnection("First", null)));
        task.setEvents(List.of(event));
        final ElementNode first = new ElementNode("First", "First", ELEMENT_TYPE);
        first.setConnectedTo(List.of(new ElementConnection("Second", null)));
        final BpmnIntermediateModel model = new BpmnIntermediateModel();
        model.setNodes(List.of(task, first, new ElementNode("Second", "Second", ELEMENT_TYPE)));

        final GeneratedOutputScope scope = GeneratedOutputScope.of(model, BpmnComponentLibrary.defaultLibrary());

        assertEquals("errorCode", scope.availableTo("Second", "entryScript").get("errorCode"));
    }

    @Test
    void aPersistentOutputIsOfferedInsideTheSubprocessesCalledAfterTheEvent() {
        final ElementNode task = new ElementNode("Task", "Task", ELEMENT_TYPE);
        final BoundaryEventAttachment event = new BoundaryEventAttachment();
        event.setId("Guard");
        event.setEventType("errorBoundaryEvent");
        event.setInputs(List.of(ElementNodeInput.createInputFromAttribute("errorCodeVariable", "failureCode", true)));
        event.setConnectedTo(List.of(new ElementConnection("Call", null)));
        task.setEvents(List.of(event));
        final ElementNode call = new ElementNode("Call", "Call", "subprocessCallNode");
        call.setInputs(List.of(ElementNodeInput.createInputFromAttribute("subProcessId", "SP1", true)));
        final BpmnIntermediateModel body = new BpmnIntermediateModel();
        body.setSubProcessConfig(new org.rj.modelgen.bpmn.intrep.model.SubProcessConfig("SP1", "Handler", false));
        body.setNodes(List.of(new ElementNode("InBody", "InBody", ELEMENT_TYPE)));
        final BpmnIntermediateModel model = new BpmnIntermediateModel();
        model.setNodes(List.of(task, call));
        model.setSubModels(List.of(body));

        final var offered = GeneratedOutputScope.of(model, BpmnComponentLibrary.defaultLibrary()).availableTo("InBody", "entryScript");

        assertEquals("failureCode", offered.get("errorCode"));
    }

    @Test
    void theLibraryShowsWhereEachGeneratedOutputCanBeRead() {
        final String kept = BpmnComponentLibrary.defaultLibrary().getComponentByName("errorBoundaryEvent").orElseThrow().defaultSerialize();
        final String next = libraryWithOutput("result", "fixedPath").getComponentByName(ELEMENT_TYPE).orElseThrow().defaultSerialize();

        assertTrue(kept.contains("- errorCode (The error code of the caught error; readable in every later node)"), kept);
        assertTrue(next.contains("- result (desc; readable only in the next node)"), next);
    }

    @Test
    void theLibraryNamesTheVariablesEveryNodeCanRead() {
        assertTrue(BpmnComponentLibrary.defaultLibrary().getPersistentVariables().containsAll(Set.of("errorCode", "errorMessage")));
        assertEquals(Set.of("session"), libraryWithOutput("userName", "session.user.name").getPersistentVariables());
    }
}
