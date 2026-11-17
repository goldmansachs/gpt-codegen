package org.rj.modelgen.bpmn.generation.render;

import org.camunda.bpm.model.bpmn.Bpmn;
import org.camunda.bpm.model.bpmn.BpmnModelInstance;
import org.camunda.bpm.model.bpmn.impl.BpmnModelConstants;
import org.camunda.bpm.model.xml.instance.DomElement;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.rj.modelgen.bpmn.component.BpmnComponentLibrary;
import org.rj.modelgen.bpmn.component.globalvars.library.BpmnGlobalVariableLibrary;
import org.rj.modelgen.bpmn.generation.BpmnModelGenerationFunction;
import org.rj.modelgen.bpmn.generation.BpmnReverseRenderFunction;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.llm.util.Util;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.Namespaces.DEFAULT_NAMESPACE_URI;

class QualifiedTypeRoundTripTest {

    private static final String XSI = "http://www.w3.org/2001/XMLSchema-instance";

    // Each variant binds the BPMN namespace differently: as the default, as bpmn:, as an unrelated prefix, or both default and bpmn:.
    private record Variant(String description, String elementPrefix, String namespaces, String typePrefix) {
    }

    private static final List<Variant> VARIANTS = List.of(
            new Variant("default namespace, unprefixed type", "", "xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\"", ""),
            new Variant("bpmn prefix, prefixed type", "bpmn:", "xmlns:bpmn=\"http://www.omg.org/spec/BPMN/20100524/MODEL\"", "bpmn:"),
            new Variant("custom prefix, prefixed type", "b:", "xmlns:b=\"http://www.omg.org/spec/BPMN/20100524/MODEL\"", "b:"),
            new Variant("default namespace plus bpmn prefix, prefixed type", "",
                    "xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\" xmlns:bpmn=\"http://www.omg.org/spec/BPMN/20100524/MODEL\"", "bpmn:"));

    private static String source(String p, String namespaces, String t) {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <%1$sdefinitions %2$s xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" id="defs" targetNamespace="http://example.com">
                  <%1$sprocess id="P" isExecutable="true">
                    <%1$sstartEvent id="Start"><%1$soutgoing>F1</%1$soutgoing></%1$sstartEvent>
                    <%1$ssequenceFlow id="F1" sourceRef="Start" targetRef="Task"/>
                    <%1$sserviceTask id="Task" name="Work"><%1$sincoming>F1</%1$sincoming><%1$soutgoing>F2</%1$soutgoing></%1$sserviceTask>
                    <%1$sboundaryEvent id="Reminder" name="Reminder" cancelActivity="false" attachedToRef="Task">
                      <%1$soutgoing>F3</%1$soutgoing>
                      <%1$stimerEventDefinition id="Timer"><%1$stimeCycle xsi:type="%3$stFormalExpression">${payload.reminder}</%1$stimeCycle></%1$stimerEventDefinition>
                    </%1$sboundaryEvent>
                    <%1$sboundaryEvent id="Created" name="Created" cancelActivity="false" attachedToRef="Task">
                      <%1$soutgoing>F4</%1$soutgoing>
                      <%1$sconditionalEventDefinition id="Cond"><%1$scondition xsi:type="%3$stFormalExpression">${true}</%1$scondition></%1$sconditionalEventDefinition>
                    </%1$sboundaryEvent>
                    <%1$sexclusiveGateway id="Gate" default="F6"><%1$sincoming>F2</%1$sincoming><%1$soutgoing>F5</%1$soutgoing><%1$soutgoing>F6</%1$soutgoing></%1$sexclusiveGateway>
                    <%1$ssequenceFlow id="F2" sourceRef="Task" targetRef="Gate"/>
                    <%1$ssequenceFlow id="F5" sourceRef="Gate" targetRef="Done"><%1$sconditionExpression xsi:type="%3$stFormalExpression">${payload.a != null &amp;&amp; payload.b != null}</%1$sconditionExpression></%1$ssequenceFlow>
                    <%1$ssequenceFlow id="F6" sourceRef="Gate" targetRef="Remind"/>
                    <%1$ssequenceFlow id="F3" sourceRef="Reminder" targetRef="Remind"/>
                    <%1$ssequenceFlow id="F4" sourceRef="Created" targetRef="Remind"/>
                    <%1$sserviceTask id="Loop" name="Loop">
                      <%1$smultiInstanceLoopCharacteristics><%1$sloopCardinality xsi:type="%3$stFormalExpression">3</%1$sloopCardinality><%1$scompletionCondition xsi:type="%3$stFormalExpression">${done}</%1$scompletionCondition></%1$smultiInstanceLoopCharacteristics>
                    </%1$sserviceTask>
                    <%1$sendEvent id="Done"><%1$sincoming>F5</%1$sincoming></%1$sendEvent>
                    <%1$sendEvent id="Remind"><%1$sincoming>F3</%1$sincoming><%1$sincoming>F4</%1$sincoming><%1$sincoming>F6</%1$sincoming></%1$sendEvent>
                  </%1$sprocess>
                </%1$sdefinitions>
                """.formatted(p, namespaces, t);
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
        String xml = assertDoesNotThrow(() -> Bpmn.convertToString(rendered), "the rendered model must satisfy the BPMN schema");
        return Bpmn.readModelFromStream(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
    }

    private static void rename(BpmnIntermediateModel model, String id) {
        model.getNodes().forEach(node -> {
            if (id.equals(node.getId())) node.setName("Renamed " + id);
            if (node.getEvents() != null) node.getEvents().stream().filter(e -> id.equals(e.getId())).forEach(e -> e.setName("Renamed " + id));
        });
    }

    private static List<DomElement> typed(DomElement element, List<DomElement> into) {
        if (element.hasAttribute(XSI, "type")) into.add(element);
        element.getChildElements().forEach(child -> typed(child, into));
        return into;
    }

    private static void assertTypesResolveToBpmn(BpmnModelInstance rendered, int expectedMinimum) {
        List<DomElement> typed = typed(rendered.getDocument().getRootElement(), new ArrayList<>());
        assertTrue(typed.size() >= expectedMinimum, "typed expressions must survive: " + typed.size());
        for (DomElement element : typed) {
            String value = element.getAttribute(XSI, "type");
            int colon = value.indexOf(':');
            assertTrue(colon > 0, element.getLocalName() + " type must be prefixed: " + value);
            assertEquals(element.lookupPrefix(BpmnModelConstants.BPMN20_NS), value.substring(0, colon), element.getLocalName() + " type must use a prefix bound to the BPMN namespace: " + value);
            assertEquals("tFormalExpression", value.substring(colon + 1));
        }
    }

    private static void assertConditionIntact(BpmnModelInstance rendered) {
        DomElement process = rendered.getDocument().getRootElement().getChildElementsByNameNs(BpmnModelConstants.BPMN20_NS, "process").get(0);
        DomElement condition = process.getChildElementsByNameNs(BpmnModelConstants.BPMN20_NS, "sequenceFlow").stream()
                .filter(flow -> "F5".equals(flow.getAttribute("id"))).findFirst().orElseThrow()
                .getChildElementsByNameNs(BpmnModelConstants.BPMN20_NS, "conditionExpression").get(0);
        assertTrue(condition.getTextContent().contains(" && "), "the && operator must survive as text: " + condition.getTextContent());
        String xml = Bpmn.convertToString(rendered);
        assertTrue(xml.contains("&amp;&amp;"), "the && operator must be XML-escaped");
        assertFalse(xml.contains("&&"), "no raw ampersands may reach the document");
    }

    @TestFactory
    Stream<DynamicTest> anUntouchedEditKeepsEveryTypedExpressionValid() {
        return VARIANTS.stream().map(v -> dynamicTest(v.description(), () -> {
            BpmnModelInstance rendered = renderAfterEdit(source(v.elementPrefix(), v.namespaces(), v.typePrefix()), model -> rename(model, "Done"));

            assertTypesResolveToBpmn(rendered, 3);
            assertConditionIntact(rendered);
        }));
    }

    @TestFactory
    Stream<DynamicTest> aTouchedEditKeepsEveryTypedExpressionValid() {
        return VARIANTS.stream().map(v -> dynamicTest(v.description(), () -> {
            BpmnModelInstance rendered = renderAfterEdit(source(v.elementPrefix(), v.namespaces(), v.typePrefix()), model -> {
                rename(model, "Reminder");
                rename(model, "Created");
                rename(model, "Loop");
                rename(model, "Gate");
            });

            assertTypesResolveToBpmn(rendered, 3);
            assertConditionIntact(rendered);
        }));
    }
}
