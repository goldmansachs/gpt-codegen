package org.rj.modelgen.bpmn.intrep.model.snapshot;

import org.camunda.bpm.model.bpmn.BpmnModelInstance;
import org.camunda.bpm.model.bpmn.impl.BpmnModelConstants;
import org.camunda.bpm.model.bpmn.instance.Definitions;
import org.camunda.bpm.model.bpmn.instance.Process;
import org.camunda.bpm.model.xml.instance.DomElement;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerConfigurationException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** XML helpers for snapshot fragments, independent of the Camunda model API. */
final class SnapshotXml {

    static final String BPMN_NS = BpmnModelConstants.BPMN20_NS;
    static final String BPMNDI_NS = BpmnModelConstants.BPMNDI_NS;

    /** Children that are elements of the flow in their own right, recorded separately or regenerated. */
    static final Set<String> FLOW_CHILDREN = Set.of(
            "startEvent", "endEvent", "intermediateCatchEvent", "intermediateThrowEvent", "boundaryEvent",
            "task", "userTask", "serviceTask", "scriptTask", "sendTask", "receiveTask", "manualTask", "businessRuleTask",
            "callActivity", "subProcess", "transaction", "adHocSubProcess",
            "exclusiveGateway", "inclusiveGateway", "parallelGateway", "eventBasedGateway", "complexGateway",
            "sequenceFlow", "dataObject", "dataObjectReference", "dataStoreReference", "laneSet",
            "textAnnotation", "association", "group", "incoming", "outgoing");

    private static final TransformerFactory TRANSFORMER_FACTORY = createSecureTransformerFactory();

    private SnapshotXml() {
    }

    private static TransformerFactory createSecureTransformerFactory() {
        TransformerFactory factory = TransformerFactory.newInstance();
        try {
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "");
        } catch (TransformerConfigurationException e) {
            throw new IllegalStateException("Cannot configure secure TransformerFactory", e);
        }
        return factory;
    }

    static Document parse(String xml) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            return factory.newDocumentBuilder().parse(new InputSource(new StringReader(xml)));
        } catch (Exception e) {
            throw new IllegalArgumentException("Cannot parse XML fragment", e);
        }
    }

    static Element parseElement(String xml) {
        return parse(xml).getDocumentElement();
    }

    static String serialize(Element element) {
        try {
            Transformer transformer;
            // JAXP doesn't guarantee TransformerFactory is thread-safe; the Transformer it returns is ours alone
            synchronized (TRANSFORMER_FACTORY) {
                transformer = TRANSFORMER_FACTORY.newTransformer();
            }
            transformer.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes");
            StringWriter writer = new StringWriter();
            transformer.transform(new DOMSource(element), new StreamResult(writer));
            return writer.toString();
        } catch (Exception e) {
            throw new IllegalStateException("Cannot serialize XML fragment", e);
        }
    }

    static String serializeWithoutFlowChildren(Element element) {
        Element copy = (Element) element.cloneNode(true);
        for (Element child : childElements(copy)) {
            if (BPMN_NS.equals(child.getNamespaceURI()) && FLOW_CHILDREN.contains(child.getLocalName())) {
                copy.removeChild(child);
            }
        }
        return serialize(copy);
    }

    static String serializeShallow(Element element) {
        Element copy = (Element) element.cloneNode(false);
        return serialize(copy);
    }

    static List<Element> childElements(Element parent) {
        List<Element> children = new ArrayList<>();
        NodeList nodes = parent.getChildNodes();
        for (int i = 0; i < nodes.getLength(); i++) {
            if (nodes.item(i) instanceof Element child) children.add(child);
        }
        return children;
    }

    /** The single process that is a direct child of the document's definitions, as opposed to one called into. */
    static DomElement topLevelProcess(BpmnModelInstance modelInstance) {
        return modelInstance.getModelElementsByType(Process.class).stream()
                .filter(p -> p.getParentElement() instanceof Definitions)
                .findFirst()
                .map(Process::getDomElement)
                .orElse(null);
    }

    static String text(Element element) {
        StringBuilder text = new StringBuilder();
        NodeList nodes = element.getChildNodes();
        for (int i = 0; i < nodes.getLength(); i++) {
            Node node = nodes.item(i);
            if (node.getNodeType() == Node.TEXT_NODE || node.getNodeType() == Node.CDATA_SECTION_NODE) {
                text.append(node.getNodeValue());
            }
        }
        return text.toString();
    }
}
