package org.rj.modelgen.llm.statemodel.data.common;

public enum StandardModelData {
    State,
    Signal,
    InputSignal,
    OutputSignal,
    SessionId,
    Request,
    Context,
    Llm,
    Temperature,
    Prompt,
    IntermediateModel,
    ModelAssets,
    ModelResponse,
    ResponseContent,
    ValidationMessages,
    GeneratedModel,
    CanvasModel,
    ModelValidationMessages,
    ErrorDetail,
    Cancel,
    Commentary,
    ModelChanged;

    @Override
    public String toString() {
        return Character.toLowerCase(name().charAt(0)) + name().substring(1);
    }
}
