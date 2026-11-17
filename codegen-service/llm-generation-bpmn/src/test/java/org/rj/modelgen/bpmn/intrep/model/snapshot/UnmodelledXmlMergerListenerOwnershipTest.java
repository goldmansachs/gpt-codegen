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

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UnmodelledXmlMergerListenerOwnershipTest {

    private static final List<String> PLATFORM_NAMESPACES = List.of("http://activiti.org/bpmn", "http://camunda.org/schema/1.0/bpmn");
    private static final String TASK_ID = "UserTask_1";

    private static void addListener(DomElement extensionRoot, String namespace, String event, String attribute, String value) {
        DomElement listener = extensionRoot.getDocument().createElement(namespace, "executionListener");
        listener.setAttribute("event", event);
        if (attribute == null) {
            DomElement script = extensionRoot.getDocument().createElement(namespace, "script");
            script.setAttribute("scriptFormat", "groovy");
            script.setTextContent("println 'x'");
            listener.appendChild(script);
        } else {
            listener.setAttribute(attribute, value);
        }
        extensionRoot.appendChild(listener);
    }

    private static BpmnModelInstance sourceWithListeners(String namespace) {
        BpmnModelInstance source = Bpmn.createExecutableProcess("P").startEvent().userTask(TASK_ID).endEvent().done();
        UserTask task = source.getModelElementById(TASK_ID);
        ExtensionElements extensionElements = source.newInstance(ExtensionElements.class);
        task.setExtensionElements(extensionElements);
        DomElement root = extensionElements.getDomElement();
        addListener(root, namespace, "start", null, null);
        addListener(root, namespace, "end", "class", "com.example.AuditListener");
        addListener(root, namespace, "end", "delegateExpression", "${auditListener}");
        addListener(root, namespace, "end", "expression", "${audit.record(execution)}");
        addListener(root, namespace, "end", null, null);
        addListener(root, namespace, "take", null, null);
        return source;
    }

    private static List<String> listeners(BpmnModelInstance model) {
        UserTask task = model.getModelElementById(TASK_ID);
        if (task.getExtensionElements() == null) return List.of();
        List<String> found = new ArrayList<>();
        for (DomElement child : task.getExtensionElements().getDomElement().getChildElements()) {
            if (!"executionListener".equals(child.getLocalName())) continue;
            String kind = child.hasAttribute("class") ? "class" : child.hasAttribute("delegateExpression") ? "delegateExpression"
                    : child.hasAttribute("expression") ? "expression" : "script";
            found.add(child.getAttribute("event") + "/" + kind);
        }
        return found;
    }

    private static BpmnModelInstance mergeTouchedNode(String namespace) {
        ElementNodeInput marker = new ElementNodeInput();
        marker.setName("marker");
        marker.setValue("before");
        ElementNode node = new ElementNode(TASK_ID, TASK_ID, "userTask");
        node.setInputs(new ArrayList<>(List.of(marker)));
        BpmnIntermediateModel model = new BpmnIntermediateModel();
        model.setNodes(new ArrayList<>(List.of(node)));
        BpmnReverseRenderSnapshot snapshot = ReverseRenderSnapshotRecorder.record(sourceWithListeners(namespace), model);

        marker.setValue("after");
        BpmnModelInstance rendered = Bpmn.createExecutableProcess("P").startEvent().userTask(TASK_ID).endEvent().done();
        new UnmodelledXmlMerger(snapshot, BpmnComponentLibrary.defaultLibrary()).merge(rendered, model);
        return rendered;
    }

    @Test
    void listenersTheRendererNeverWritesSurviveOnATouchedNode() {
        for (String namespace : PLATFORM_NAMESPACES) {
            BpmnModelInstance rendered = mergeTouchedNode(namespace);

            assertDoesNotThrow(() -> Bpmn.convertToString(rendered));
            List<String> kept = listeners(rendered);
            assertTrue(kept.contains("end/class"), namespace + ": " + kept);
            assertTrue(kept.contains("end/delegateExpression"), namespace + ": " + kept);
            assertTrue(kept.contains("end/expression"), namespace + ": " + kept);
            assertTrue(kept.contains("take/script"), "a script listener on an event the renderer never writes is not its to drop: " + kept);
        }
    }

    @Test
    void theRendererOwnedScriptListenersAreNotRestoredWhenTheEditRemovedThem() {
        for (String namespace : PLATFORM_NAMESPACES) {
            List<String> kept = listeners(mergeTouchedNode(namespace));

            assertFalse(kept.contains("start/script"), namespace + ": entryScript was removed by the edit and must not come back: " + kept);
            assertFalse(kept.contains("end/script"), namespace + ": exitScript was removed by the edit and must not come back: " + kept);
            assertEquals(4, kept.size(), namespace + ": " + kept);
        }
    }

    @Test
    void scriptListenersTheReverseRenderDoesNotModelSurviveATouchedNode() {
        for (String namespace : PLATFORM_NAMESPACES) {
            BpmnModelInstance source = Bpmn.createExecutableProcess("P").startEvent().userTask(TASK_ID).endEvent().done();
            UserTask task = source.getModelElementById(TASK_ID);
            ExtensionElements extensionElements = source.newInstance(ExtensionElements.class);
            task.setExtensionElements(extensionElements);
            DomElement root = extensionElements.getDomElement();
            addScriptListener(root, namespace, "start", "first()");
            addScriptListener(root, namespace, "start", "second()");
            addScriptListener(root, namespace, "end", "   ");
            addScriptListener(root, namespace, "end", "last()");

            List<String> kept = scriptsAfterTouchedMerge(source);

            assertFalse(kept.contains("start/first()"), namespace + ": the modelled entryScript was removed by the edit: " + kept);
            assertTrue(kept.contains("start/second()"), namespace + ": a second script listener is not the renderer's to drop: " + kept);
            assertTrue(kept.contains("end/   "), namespace + ": a script-less end listener is not the renderer's to drop: " + kept);
            assertFalse(kept.contains("end/last()"), namespace + ": the modelled exitScript was removed by the edit: " + kept);
        }
    }

    private static void addScriptListener(DomElement extensionRoot, String namespace, String event, String text) {
        DomElement listener = extensionRoot.getDocument().createElement(namespace, "executionListener");
        listener.setAttribute("event", event);
        DomElement script = extensionRoot.getDocument().createElement(namespace, "script");
        script.setAttribute("scriptFormat", "groovy");
        script.setTextContent(text);
        listener.appendChild(script);
        extensionRoot.appendChild(listener);
    }

    private static List<String> scriptsAfterTouchedMerge(BpmnModelInstance source) {
        ElementNodeInput marker = new ElementNodeInput();
        marker.setName("marker");
        marker.setValue("before");
        ElementNode node = new ElementNode(TASK_ID, TASK_ID, "userTask");
        node.setInputs(new ArrayList<>(List.of(marker)));
        BpmnIntermediateModel model = new BpmnIntermediateModel();
        model.setNodes(new ArrayList<>(List.of(node)));
        BpmnReverseRenderSnapshot snapshot = ReverseRenderSnapshotRecorder.record(source, model);

        marker.setValue("after");
        BpmnModelInstance rendered = Bpmn.createExecutableProcess("P").startEvent().userTask(TASK_ID).endEvent().done();
        new UnmodelledXmlMerger(snapshot, BpmnComponentLibrary.defaultLibrary()).merge(rendered, model);

        UserTask task = rendered.getModelElementById(TASK_ID);
        List<String> found = new ArrayList<>();
        if (task.getExtensionElements() == null) return found;
        for (DomElement child : task.getExtensionElements().getDomElement().getChildElements()) {
            if ("executionListener".equals(child.getLocalName())) {
                found.add(child.getAttribute("event") + "/" + child.getChildElements().get(0).getTextContent());
            }
        }
        return found;
    }
}
