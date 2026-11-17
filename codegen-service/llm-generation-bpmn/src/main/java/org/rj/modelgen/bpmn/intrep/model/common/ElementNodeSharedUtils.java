package org.rj.modelgen.bpmn.intrep.model.common;

import org.camunda.bpm.model.bpmn.impl.BpmnModelConstants;
import org.camunda.bpm.model.xml.impl.instance.DomElementImpl;
import org.camunda.bpm.model.xml.instance.DomElement;
import org.rj.modelgen.bpmn.component.BpmnComponent;
import org.rj.modelgen.bpmn.intrep.model.ElementNodeInput;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.w3c.dom.Attr;
import org.w3c.dom.Element;

import java.lang.reflect.Field;
import java.security.SecureRandom;
import java.util.List;
import java.util.Optional;

import static org.camunda.bpm.model.bpmn.impl.BpmnModelConstants.ACTIVITI_NS;
import static org.camunda.bpm.model.bpmn.impl.BpmnModelConstants.CAMUNDA_NS;

public class ElementNodeSharedUtils {

    private static final Logger LOG = LoggerFactory.getLogger(ElementNodeSharedUtils.class);
    private static final SecureRandom RNG = new SecureRandom();
    private static final char[] BASE36 = "0123456789abcdefghijklmnopqrstuvwxyz".toCharArray();

    public static final List<String> CAMUNDA_PLATFORM_NAMESPACES = List.of(ACTIVITI_NS, CAMUNDA_NS);

    private static String randomId(int length) {
        char[] out = new char[length];
        for (int i = 0; i < length; i++) {
            out[i] = BASE36[RNG.nextInt(BASE36.length)];
        }
        return new String(out);
    }

    public static String generateRandomId() {
        return randomId(7);
    }

    // Marks a timer/condition element as a formal (FEEL-less) expression, matching every BPMN authoring tool's convention.
    public static void markAsFormalExpression(DomElement element) {
        String prefix = Optional.ofNullable(element.lookupPrefix(BpmnModelConstants.BPMN20_NS)).orElse("bpmn");
        element.setAttribute(BpmnModelConstants.XSI_NS, "type", prefix + ":tFormalExpression");
    }

    public static String extractAttributeValue(DomElement dom, String modelNamespace, String requiredName) {
        // check for attribute in provided namespace
        if (modelNamespace != null && dom.hasAttribute(modelNamespace, requiredName)) {
            return valueOrEmpty(dom.getAttribute(modelNamespace, requiredName));
        }

        // check for attribute without namespace if not found in provided namespace
        if (dom.hasAttribute(requiredName) && isSpecified(dom, null, requiredName)) {
            return valueOrEmpty(dom.getAttribute(requiredName));
        }

        // check for attribute in default namespace if not found in provided namespace
        String namespace = dom.getNamespaceURI();
        if (namespace != null && !namespace.equals(modelNamespace) && dom.hasAttribute(namespace, requiredName) && isSpecified(dom, namespace, requiredName)) {
            return valueOrEmpty(dom.getAttribute(namespace, requiredName));
        }

        return extractCamundaPlatformAttribute(dom, requiredName);
    }

    /** Null if the attribute is in neither platform namespace. */
    public static String extractCamundaPlatformAttribute(DomElement dom, String localName) {
        for (String platformNamespace : CAMUNDA_PLATFORM_NAMESPACES) {
            if (dom.hasAttribute(platformNamespace, localName)) {
                return valueOrEmpty(dom.getAttribute(platformNamespace, localName));
            }
        }
        return null;
    }

    // DomElement.getAttribute returns null for a present-but-empty attribute
    private static String valueOrEmpty(String value) {
        return value != null ? value : "";
    }

    /** False for attributes that schema validation filled in with their default value, i.e. not in the source XML. */
    private static boolean isSpecified(DomElement dom, String namespace, String localName) {
        if (!(dom instanceof DomElementImpl)) return true;
        try {
            if (RAW_ELEMENT == null) return true;
            Element element = (Element) RAW_ELEMENT.get(dom);
            Attr attr = namespace == null ? element.getAttributeNode(localName) : element.getAttributeNodeNS(namespace, localName);
            return attr == null || attr.getSpecified();
        } catch (ReflectiveOperationException | RuntimeException e) {
            return true;
        }
    }

    private static final Field RAW_ELEMENT = rawElementField();

    private static Field rawElementField() {
        try {
            Field field = DomElementImpl.class.getDeclaredField("element");
            field.setAccessible(true);
            return field;
        } catch (ReflectiveOperationException | RuntimeException e) {
            LOG.warn("Could not access DomElementImpl.element via reflection; schema-default attribute filtering is disabled", e);
            return null;
        }
    }

    public static String getAttrName(ElementNodeInput input, BpmnComponent elementDefinition) {
        return elementDefinition.getInputVariable(input.getName())
                .map(ElementNodeSharedUtils::getLookupName)
                .orElse(input.getName());
    }

    public static String getLookupName(BpmnComponent.InputVariable iv) {
        return iv.getAlias() != null ? iv.getAlias() : iv.getName();
    }
}
