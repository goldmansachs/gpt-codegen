package org.rj.modelgen.bpmn.intrep.model.snapshot;

import org.camunda.bpm.model.bpmn.Bpmn;
import org.camunda.bpm.model.bpmn.BpmnModelInstance;
import org.camunda.bpm.model.bpmn.instance.ExtensionElements;
import org.camunda.bpm.model.bpmn.instance.UserTask;
import org.camunda.bpm.model.xml.instance.DomElement;
import org.junit.jupiter.api.Test;
import org.rj.modelgen.bpmn.component.BpmnComponentLibrary;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.bpmn.intrep.model.ElementNode;
import org.rj.modelgen.bpmn.intrep.model.ElementNodeInput;
import org.w3c.dom.Element;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class UnmodelledXmlMergerSourcePreservationPolicyTest {
    private static final String CUSTOM_NS = "urn:test:settings";
    private static final String TASK_ID = "Task";

    private static class OwningNode extends ElementNode {
        private final boolean preserveReferencedDefinition;

        OwningNode(boolean preserveReferencedDefinition) {
            super(TASK_ID, TASK_ID, "userTask");
            this.preserveReferencedDefinition = preserveReferencedDefinition;
            setInputs(new ArrayList<>(List.of(ElementNodeInput.createConstant("marker", "before"))));
        }

        @Override
        public Collection<String> getManagedXmlElements() {
            return List.of("opaqueDefinition");
        }

        @Override
        public Collection<Element> getPreservedSourceXmlElements(Element source) {
            return preserveReferencedDefinition ? SnapshotXml.childElements(source).stream()
                    .filter(child -> "extensionElements".equals(child.getLocalName()))
                    .flatMap(child -> SnapshotXml.childElements(child).stream())
                    .filter(child -> "retained".equals(child.getAttribute("id"))).toList() : List.of();
        }
    }

    private static BpmnModelInstance model() {
        return Bpmn.createExecutableProcess("Process").startEvent().userTask(TASK_ID).endEvent().done();
    }

    private static DomElement definition(BpmnModelInstance model, String id, String value) {
        UserTask task = model.getModelElementById(TASK_ID);
        if (task.getExtensionElements() == null) {
            task.setExtensionElements(model.newInstance(ExtensionElements.class));
        }
        DomElement definition = model.getDocument().createElement(CUSTOM_NS, "opaqueDefinition");
        definition.setAttribute("id", id);
        definition.setAttribute("value", value);
        task.getExtensionElements().getDomElement().appendChild(definition);
        return definition;
    }

    private static List<DomElement> merge(boolean preserve, boolean explicitEdit) {
        return merge(preserve, explicitEdit, false);
    }

    private static List<DomElement> merge(boolean preserve, boolean explicitEdit, boolean foreignDefinition) {
        OwningNode node = new OwningNode(preserve);
        BpmnIntermediateModel intermediate = new BpmnIntermediateModel();
        intermediate.setNodes(new ArrayList<>(List.of(node)));
        BpmnModelInstance source = model();
        definition(source, "retained", "before");
        definition(source, "removed", "obsolete");
        if (foreignDefinition) {
            UserTask task = source.getModelElementById(TASK_ID);
            DomElement foreign = source.getDocument().createElement("urn:vendor", "opaqueDefinition");
            foreign.setAttribute("id", "foreign");
            foreign.setAttribute("value", "preserve vendor data");
            task.getExtensionElements().getDomElement().appendChild(foreign);
        }
        BpmnReverseRenderSnapshot snapshot = ReverseRenderSnapshotRecorder.record(source, intermediate);
        node.getInputs().get(0).setValue("after");
        BpmnModelInstance rendered = model();
        if (explicitEdit) definition(rendered, "retained", "after");
        new UnmodelledXmlMerger(snapshot, BpmnComponentLibrary.defaultLibrary(), List.of(), CUSTOM_NS).merge(rendered, intermediate);
        UserTask task = rendered.getModelElementById(TASK_ID);
        return task.getExtensionElements() == null ? List.of() : task.getExtensionElements().getDomElement().getChildElements();
    }

    @Test
    void preservesOnlyTheReferencedOwnedDefinitionOnAnEditedNode() {
        List<DomElement> definitions = merge(true, false);
        assertEquals(1, definitions.size());
        assertEquals("retained", definitions.get(0).getAttribute("id"));
        assertEquals("before", definitions.get(0).getAttribute("value"));
    }

    @Test
    void anOwnedDefinitionWithoutPreservationIsRemoved() {
        assertEquals(0, merge(false, false).size());
    }

    @Test
    void preservationDoesNotOverwriteAnExplicitlyRenderedChange() {
        List<DomElement> definitions = merge(true, true);
        assertEquals(1, definitions.size());
        assertEquals("retained", definitions.get(0).getAttribute("id"));
        assertEquals("after", definitions.get(0).getAttribute("value"));
    }

    @Test
    void matchingElementNamesDoNotClaimForeignNamespaceContent() {
        List<DomElement> definitions = merge(false, false, true);
        assertEquals(1, definitions.size());
        assertEquals("urn:vendor", definitions.get(0).getNamespaceURI());
        assertEquals("preserve vendor data", definitions.get(0).getAttribute("value"));
    }
}
