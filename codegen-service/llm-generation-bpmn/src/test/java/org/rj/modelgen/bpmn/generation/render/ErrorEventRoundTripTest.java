package org.rj.modelgen.bpmn.generation.render;

import org.camunda.bpm.model.bpmn.Bpmn;
import org.camunda.bpm.model.bpmn.BpmnModelInstance;
import org.camunda.bpm.model.bpmn.instance.BoundaryEvent;
import org.camunda.bpm.model.bpmn.instance.EndEvent;
import org.camunda.bpm.model.bpmn.instance.Error;
import org.camunda.bpm.model.bpmn.instance.ErrorEventDefinition;
import org.junit.jupiter.api.Test;
import org.rj.modelgen.bpmn.component.BpmnComponentLibrary;
import org.rj.modelgen.bpmn.component.globalvars.library.BpmnGlobalVariableLibrary;
import org.rj.modelgen.bpmn.generation.BpmnModelGenerationFunction;
import org.rj.modelgen.bpmn.generation.BpmnReverseRenderFunction;
import org.rj.modelgen.bpmn.intrep.model.BoundaryEventAttachment;
import org.rj.modelgen.bpmn.intrep.model.NodeOrigin;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.bpmn.intrep.model.ElementNodeInput;
import org.rj.modelgen.llm.util.Util;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.Namespaces.DEFAULT_NAMESPACE_URI;

class ErrorEventRoundTripTest {

    private static final String SOURCE = """
            <?xml version="1.0" encoding="UTF-8"?>
            <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL" id="defs" targetNamespace="http://example.com">
              <bpmn:process id="P" isExecutable="true">
                <bpmn:startEvent id="Start"><bpmn:outgoing>F1</bpmn:outgoing></bpmn:startEvent>
                <bpmn:sequenceFlow id="F1" sourceRef="Start" targetRef="Task"/>
                <bpmn:serviceTask id="Task" name="Work"><bpmn:incoming>F1</bpmn:incoming><bpmn:outgoing>F2</bpmn:outgoing></bpmn:serviceTask>
                <bpmn:boundaryEvent id="Guard" name="Failed" attachedToRef="Task">
                  <bpmn:outgoing>F3</bpmn:outgoing>
                  <bpmn:errorEventDefinition id="ErrDef" errorRef="Error_src"/>
                </bpmn:boundaryEvent>
                <bpmn:sequenceFlow id="F2" sourceRef="Task" targetRef="Done"/>
                <bpmn:sequenceFlow id="F3" sourceRef="Guard" targetRef="Failure"/>
                <bpmn:endEvent id="Done"><bpmn:incoming>F2</bpmn:incoming></bpmn:endEvent>
                <bpmn:endEvent id="Failure" name="Failure"><bpmn:incoming>F3</bpmn:incoming><bpmn:errorEventDefinition errorRef="Error_src"/></bpmn:endEvent>
              </bpmn:process>
              <bpmn:error id="Error_src" name="Source error name" errorCode="com.example.failed"/>
            </bpmn:definitions>
            """;

    private static BpmnModelInstance renderAfterEdit(Consumer<BpmnIntermediateModel> edit) {
        return renderAfterEdit(SOURCE, edit);
    }

    private static BpmnModelInstance renderAfterEdit(String sourceXml, Consumer<BpmnIntermediateModel> edit) {
        BpmnComponentLibrary library = BpmnComponentLibrary.defaultLibrary();
        var source = Bpmn.readModelFromStream(new ByteArrayInputStream(sourceXml.getBytes(StandardCharsets.UTF_8)));
        BpmnIntermediateModel reverseRendered = new BpmnReverseRenderFunction(library, BpmnGlobalVariableLibrary.empty(), DEFAULT_NAMESPACE_URI)
                .reverseRenderModelToIR(source, null, null).getValue();
        BpmnIntermediateModel edited = Util.deserializeOrThrow(reverseRendered.serialize(), BpmnIntermediateModel.class);
        edit.accept(edited);
        BpmnModelInstance rendered = new BpmnModelGenerationFunction(new BasicBpmnModelGenerator())
                .generateModel(edited, library, null, reverseRendered.getReverseRenderSnapshot()).getValue();
        return Bpmn.readModelFromStream(new ByteArrayInputStream(Bpmn.convertToString(rendered).getBytes(StandardCharsets.UTF_8)));
    }

    private static void rename(BpmnIntermediateModel model, String id) {
        model.getNodes().forEach(node -> {
            if (id.equals(node.getId())) node.setName("Renamed " + id);
            if (node.getEvents() != null) node.getEvents().stream().filter(e -> id.equals(e.getId())).forEach(e -> e.setName("Renamed " + id));
        });
    }

    private static void assertSourceErrorIntact(BpmnModelInstance rendered) {
        List<Error> errors = new ArrayList<>(rendered.getModelElementsByType(Error.class));
        assertEquals(1, errors.size(), "exactly one root error");
        assertEquals("Error_src", errors.get(0).getId());
        assertEquals("Source error name", errors.get(0).getName());
        assertEquals("com.example.failed", errors.get(0).getErrorCode());
    }

    @Test
    void anUntouchedErrorBoundaryEventKeepsItsRootError() {
        BpmnModelInstance rendered = renderAfterEdit(model -> rename(model, "Done"));

        assertSourceErrorIntact(rendered);
        BoundaryEvent guard = rendered.getModelElementById("Guard");
        assertEquals("Error_src", ((ErrorEventDefinition) guard.getEventDefinitions().iterator().next()).getError().getId());
    }

    @Test
    void aTouchedErrorBoundaryEventAndErrorEndEventStillReferenceTheOriginalRootError() {
        BpmnModelInstance rendered = renderAfterEdit(model -> {
            rename(model, "Guard");
            rename(model, "Failure");
        });

        assertSourceErrorIntact(rendered);
        BoundaryEvent guard = rendered.getModelElementById("Guard");
        assertEquals("Error_src", ((ErrorEventDefinition) guard.getEventDefinitions().iterator().next()).getError().getId());
        EndEvent failure = rendered.getModelElementById("Failure");
        assertEquals("Error_src", ((ErrorEventDefinition) failure.getEventDefinitions().iterator().next()).getError().getId());
    }

    @Test
    void aTouchedEventKeepsNoGeneratedIdOnItsEventDefinitionWhenTheSourceHadNone() {
        BpmnModelInstance rendered = renderAfterEdit(model -> rename(model, "Failure"));

        EndEvent failure = rendered.getModelElementById("Failure");
        assertNull(failure.getEventDefinitions().iterator().next().getId());
    }

    @Test
    void anErrorCodeTheSourceNeverHadStillCreatesARootError() {
        BpmnModelInstance rendered = renderAfterEdit(model -> {
            ElementNodeInput code = model.getNodes().stream().filter(n -> "Failure".equals(n.getId())).findFirst().orElseThrow().findInput("errorRef").orElseThrow();
            code.setValue("com.example.other");
        });

        EndEvent failure = rendered.getModelElementById("Failure");
        Error created = ((ErrorEventDefinition) failure.getEventDefinitions().iterator().next()).getError();
        assertNotNull(created);
        assertEquals("com.example.other", created.getErrorCode());
    }

    private static final String CODELESS_SOURCE = SOURCE
            .replace("errorRef=\"Error_src\"", "errorRef=\"Error_codeless\"")
            .replace("<bpmn:error id=\"Error_src\" name=\"Source error name\" errorCode=\"com.example.failed\"/>",
                    "<bpmn:error id=\"Error_codeless\" name=\"Catch all\"/>");

    private static final String SHARED_CODE_SOURCE = SOURCE
            .replace("<bpmn:endEvent id=\"Failure\" name=\"Failure\"><bpmn:incoming>F3</bpmn:incoming><bpmn:errorEventDefinition errorRef=\"Error_src\"/>",
                    "<bpmn:endEvent id=\"Failure\" name=\"Failure\"><bpmn:incoming>F3</bpmn:incoming><bpmn:errorEventDefinition errorRef=\"Error_second\"/>")
            .replace("</bpmn:definitions>", "<bpmn:error id=\"Error_second\" name=\"Second\" errorCode=\"com.example.failed\"/></bpmn:definitions>");

    private static Error errorReferencedBy(BpmnModelInstance rendered, String eventId) {
        return rendered.getModelElementById(eventId).getChildElementsByType(ErrorEventDefinition.class).iterator().next().getError();
    }

    @Test
    void anErrorWithoutAnErrorCodeKeepsItsIdNameAndMeaningOnTouchedAndUntouchedEvents() {
        for (String touched : new String[] {"Done", "Guard"}) {
            BpmnModelInstance rendered = renderAfterEdit(CODELESS_SOURCE, model -> rename(model, touched));

            List<Error> errors = new ArrayList<>(rendered.getModelElementsByType(Error.class));
            assertEquals(1, errors.size(), touched + ": exactly one root error");
            assertEquals("Error_codeless", errors.get(0).getId(), touched);
            assertEquals("Catch all", errors.get(0).getName(), touched);
            assertNull(errors.get(0).getErrorCode(), touched + ": a catch-all error must not gain a code");
            assertEquals("Error_codeless", errorReferencedBy(rendered, "Guard").getId(), touched);
            assertEquals("Error_codeless", errorReferencedBy(rendered, "Failure").getId(), touched);
        }
    }

    @Test
    void anUntouchedEventKeepsAnErrorThatSharesItsCodeWithAnother() {
        BpmnModelInstance rendered = renderAfterEdit(SHARED_CODE_SOURCE, model -> rename(model, "Done"));

        assertEquals("Error_src", errorReferencedBy(rendered, "Guard").getId());
        assertNotNull(errorReferencedBy(rendered, "Failure"), "the reference must resolve to an error that is still emitted");
        assertEquals("Error_second", errorReferencedBy(rendered, "Failure").getId());
    }

    private static ErrorEventDefinition definitionOf(BpmnModelInstance rendered, String eventId) {
        return rendered.getModelElementById(eventId).getChildElementsByType(ErrorEventDefinition.class).iterator().next();
    }

    // in the pipeline the origins are stamped from the baseline before rendering
    private static void markAllExisting(BpmnIntermediateModel model) {
        model.getNodes().forEach(node -> {
            node.setOrigin(NodeOrigin.EXISTING);
            if (node.getEvents() != null) node.getEvents().forEach(e -> e.setOrigin(NodeOrigin.EXISTING));
        });
    }

    private static void markGenerated(BpmnIntermediateModel model, String eventId) {
        markAllExisting(model);
        model.getNodes().forEach(node -> {
            if (node.getEvents() != null) node.getEvents().stream().filter(e -> eventId.equals(e.getId())).forEach(e -> e.setOrigin(NodeOrigin.GENERATED));
        });
    }

    @Test
    void aGeneratedErrorBoundaryEventStoresTheCaughtErrorInTheVariablesTheLibraryNames() {
        BpmnModelInstance rendered = renderAfterEdit(model -> markGenerated(model, "Guard"));

        assertEquals("errorCode", definitionOf(rendered, "Guard").getCamundaErrorCodeVariable());
        assertEquals("errorMessage", definitionOf(rendered, "Guard").getCamundaErrorMessageVariable());
    }

    @Test
    void anExistingErrorEventThatWasNotChangedIsLeftWithoutVariables() {
        BpmnModelInstance rendered = renderAfterEdit(model -> { markAllExisting(model); rename(model, "Done"); });

        assertNull(definitionOf(rendered, "Guard").getCamundaErrorCodeVariable());
        assertNull(definitionOf(rendered, "Guard").getCamundaErrorMessageVariable());
    }

    @Test
    void anExistingErrorEventThatTheModelGivesVariableNamesStoresTheCaughtErrorInThem() {
        BpmnModelInstance rendered = renderAfterEdit(model -> {
            markAllExisting(model);
            model.getNodes().forEach(node -> {
                if (node.getEvents() != null) node.getEvents().stream().filter(e -> "Guard".equals(e.getId())).forEach(e -> {
                    e.getInputs().add(ElementNodeInput.createInputFromAttribute("errorCodeVariable", "failureCode", true));
                    e.getInputs().add(ElementNodeInput.createInputFromAttribute("errorMessageVariable", "failureMessage", true));
                });
            });
        });

        assertEquals("failureCode", definitionOf(rendered, "Guard").getCamundaErrorCodeVariable());
        assertEquals("failureMessage", definitionOf(rendered, "Guard").getCamundaErrorMessageVariable());
    }

    @Test
    void theVariableNamesOfAnExistingEventAreReverseRenderedAsInputs() {
        final String namedSource = namedSource();
        var source = Bpmn.readModelFromStream(new ByteArrayInputStream(namedSource.getBytes(StandardCharsets.UTF_8)));
        BpmnIntermediateModel reverseRendered = new BpmnReverseRenderFunction(BpmnComponentLibrary.defaultLibrary(), BpmnGlobalVariableLibrary.empty(), DEFAULT_NAMESPACE_URI)
                .reverseRenderModelToIR(source, null, null).getValue();

        var guard = reverseRendered.getNodes().stream().flatMap(node -> node.getEvents() == null ? Stream.<BoundaryEventAttachment>empty() : node.getEvents().stream())
                .filter(e -> "Guard".equals(e.getId())).findFirst().orElseThrow();
        assertEquals("myCode", guard.findInput("errorCodeVariable").orElseThrow().getValue());
        assertEquals("myMessage", guard.findInput("errorMessageVariable").orElseThrow().getValue());
    }

    private static String namedSource() {
        return SOURCE
                .replace("xmlns:bpmn=\"http://www.omg.org/spec/BPMN/20100524/MODEL\"", "xmlns:bpmn=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" xmlns:camunda=\"http://camunda.org/schema/1.0/bpmn\"")
                .replace("<bpmn:errorEventDefinition id=\"ErrDef\" errorRef=\"Error_src\"/>",
                        "<bpmn:errorEventDefinition id=\"ErrDef\" errorRef=\"Error_src\" camunda:errorCodeVariable=\"myCode\" camunda:errorMessageVariable=\"myMessage\"/>");
    }

    @Test
    void aTouchedBoundaryEventKeepsTheVariableNamesOfItsSource() {
        BpmnModelInstance rendered = renderAfterEdit(namedSource(), model -> { markAllExisting(model); rename(model, "Guard"); });

        assertEquals("myCode", definitionOf(rendered, "Guard").getCamundaErrorCodeVariable());
        assertEquals("myMessage", definitionOf(rendered, "Guard").getCamundaErrorMessageVariable());
    }
}
