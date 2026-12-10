package org.rj.modelgen.bpmn.intrep.model.snapshot;

import org.camunda.bpm.model.bpmn.BpmnModelInstance;
import org.rj.modelgen.bpmn.intrep.model.BpmnIntermediateModel;
import org.rj.modelgen.bpmn.intrep.model.ElementNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.w3c.dom.Node;

import java.util.List;
import java.util.Set;

import static org.rj.modelgen.bpmn.generation.BpmnConstants.NodeTypes.UNSUPPORTED_ELEMENT;
import static org.rj.modelgen.bpmn.intrep.model.snapshot.SnapshotXml.BPMN_NS;
import static org.rj.modelgen.bpmn.intrep.model.snapshot.SnapshotXml.childElements;
import static org.rj.modelgen.bpmn.intrep.model.snapshot.SnapshotXml.parseElement;

/**
 * Swaps the stand-in rendered for each UnsupportedElementNode for the source element recorded in the snapshot, so a
 * source element the component library can't express (link, signal, escalation events, a blank task...) comes back
 * exactly as it was. The rendered sequence flow references (incoming/outgoing) are kept, as the model owns the connections.
 */
public final class UnsupportedElementRestorer {

    private static final Logger LOG = LoggerFactory.getLogger(UnsupportedElementRestorer.class);
    private static final Set<String> LEADING_CHILDREN = Set.of("documentation", "extensionElements");
    private static final Set<String> FLOW_REFERENCES = Set.of("incoming", "outgoing");

    private UnsupportedElementRestorer() {
    }

    public static void restore(BpmnModelInstance modelInstance, BpmnIntermediateModel model, BpmnReverseRenderSnapshot snapshot) {
        Document document = (Document) modelInstance.getDocument().getDomSource().getNode();
        model.getAllNodesRecursive()
                .filter(node -> UNSUPPORTED_ELEMENT.equals(node.getElementType()) && node.getId() != null)
                .forEach(node -> restoreNode(document, node, snapshot));
    }

    private static Element findById(Document document, String id) {
        NodeList all = document.getElementsByTagNameNS(BPMN_NS, "*");
        for (int i = 0; i < all.getLength(); i++) {
            Element element = (Element) all.item(i);
            if (id.equals(element.getAttribute("id"))) return element;
        }
        return null;
    }

    private static void restoreNode(Document document, ElementNode node, BpmnReverseRenderSnapshot snapshot) {
        String xml = snapshot.findNode(node.getId()).map(NodeSnapshot::getElementXml).orElse(null);
        Element rendered = findById(document, node.getId());
        if (xml == null || rendered == null) {
            LOG.warn("Cannot restore unsupported element '{}': {}", node.getId(), xml == null ? "not in the reverse render snapshot" : "not rendered");
            return;
        }
        try {
            Element restored = (Element) rendered.getOwnerDocument().importNode(parseElement(xml), true);

            List<Element> flowReferences = childElements(rendered).stream()
                    .filter(c -> BPMN_NS.equals(c.getNamespaceURI()) && FLOW_REFERENCES.contains(c.getLocalName()))
                    .toList();
            Node insertBefore = childElements(restored).stream()
                    .filter(c -> !(BPMN_NS.equals(c.getNamespaceURI()) && LEADING_CHILDREN.contains(c.getLocalName())))
                    .findFirst()
                    .orElse(null);
            for (Element reference : flowReferences) {
                restored.insertBefore(reference, insertBefore);
            }
            rendered.getParentNode().replaceChild(restored, rendered);
        } catch (RuntimeException e) {
            LOG.warn("Could not restore unsupported element '{}'; it is left as a manual task", node.getId(), e);
        }
    }
}
