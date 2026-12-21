package org.rj.modelgen.bpmn.intrep.model.common;

import org.camunda.bpm.model.bpmn.BpmnModelInstance;
import org.camunda.bpm.model.bpmn.instance.BaseElement;
import org.camunda.bpm.model.bpmn.instance.ErrorEventDefinition;
import org.camunda.bpm.model.bpmn.instance.Message;
import org.camunda.bpm.model.xml.ModelInstance;
import org.rj.modelgen.bpmn.intrep.model.ElementNodeInput;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;

import static org.rj.modelgen.bpmn.generation.BpmnConstants.EventConstants.ERROR_CODE;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.EventConstants.ERROR_CODE_VARIABLE;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.EventConstants.ERROR_MESSAGE;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.EventConstants.ERROR_MESSAGE_VARIABLE;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.EventConstants.ERROR_REF;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.ReceiveTaskConstants.MESSAGE_PREFIX;

// Shared utility for resolving or creating top-level BPMN definition elements
public final class BpmnDefinitionElementResolver {

    private BpmnDefinitionElementResolver() { }

    // model-level message definition
    public static Message resolveOrCreateMessage(BpmnModelInstance modelInstance, String messageName) {
        return resolveOrCreateMessage(modelInstance, messageName, null);
    }

    /** @param preferredId the source message's id, reused when known. */
    public static Message resolveOrCreateMessage(BpmnModelInstance modelInstance, String messageName, String preferredId) {
        return resolveOrCreateDefinitionElement(
                modelInstance, Message.class,
                existing -> messageName.equals(existing.getName()),
                message -> {
                    boolean idAvailable = preferredId != null && modelInstance.getModelElementById(preferredId) == null;
                    message.setId(idAvailable ? preferredId : MESSAGE_PREFIX + UUID.randomUUID().toString().substring(0, 7));
                    message.setName(messageName);
                });
    }

    // The code an <errorEventDefinition> stands for: its referenced error's code, or the raw reference when that does not resolve.
    public static String errorCodeOf(ErrorEventDefinition definition) {
        var error = definition.getError();
        if (error != null && error.getErrorCode() != null && !error.getErrorCode().isBlank()) return error.getErrorCode();
        return definition.getDomElement().getAttribute(ERROR_REF);
    }

    /**
     * Names the variables the caught error is stored in: the event's {@code errorCodeVariable} and {@code errorMessageVariable} inputs, or
     * {@code errorCode} and {@code errorMessage}. An event of an existing model that names none keeps none.
     */
    public static void applyCaughtErrorVariables(ErrorEventDefinition definition, Optional<ElementNodeInput> codeVariable, Optional<ElementNodeInput> messageVariable, boolean isExisting) {
        final String code = valueOrDefault(codeVariable, isExisting ? null : ERROR_CODE);
        final String message = valueOrDefault(messageVariable, isExisting ? null : ERROR_MESSAGE);
        if (code != null) definition.setCamundaErrorCodeVariable(code);
        if (message != null) definition.setCamundaErrorMessageVariable(message);
    }

    /** The reverse of {@link #applyCaughtErrorVariables}: an event that already names the variables keeps its names as inputs. */
    public static void addCaughtErrorVariableInputs(ErrorEventDefinition definition, List<ElementNodeInput> inputs) {
        addInputIfNamed(inputs, ERROR_CODE_VARIABLE, definition.getCamundaErrorCodeVariable());
        addInputIfNamed(inputs, ERROR_MESSAGE_VARIABLE, definition.getCamundaErrorMessageVariable());
    }

    private static String valueOrDefault(Optional<ElementNodeInput> input, String defaultName) {
        return input.map(ElementNodeInput::getValue).filter(name -> !name.isBlank()).orElse(defaultName);
    }

    private static void addInputIfNamed(List<ElementNodeInput> inputs, String inputName, String variable) {
        if (variable != null && !variable.isBlank()) inputs.add(ElementNodeInput.createInputFromAttribute(inputName, variable, true));
    }

    // model-level error definition
    public static org.camunda.bpm.model.bpmn.instance.Error resolveOrCreateError(BpmnModelInstance modelInstance, String errorCode) {
        return resolveOrCreateDefinitionElement(
                modelInstance, org.camunda.bpm.model.bpmn.instance.Error.class,
                existing -> errorCode.equals(existing.getErrorCode()),
                error -> {
                    error.setId("Error_" + UUID.randomUUID().toString().substring(0, 7));
                    error.setErrorCode(errorCode);
                    error.setName(errorCode);
                });
    }

    // The preferred id may already be taken, e.g. by the original of a node the LLM copied.
    public static void restoreIdIfAvailable(ModelInstance modelInstance, BaseElement element, String preferredId) {
        if (preferredId != null && modelInstance.getModelElementById(preferredId) == null) {
            element.setId(preferredId);
        }
    }

    private static <T extends BaseElement> T resolveOrCreateDefinitionElement(BpmnModelInstance modelInstance, Class<T> type, Predicate<T> matcher, Consumer<T> initializer) {
        for (T existing : modelInstance.getModelElementsByType(type)) {
            if (matcher.test(existing)) return existing;
        }
        T element = modelInstance.newInstance(type);
        initializer.accept(element);
        modelInstance.getDefinitions().addChildElement(element);
        return element;
    }
}

