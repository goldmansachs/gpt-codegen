package org.rj.modelgen.llm.models.generation.multilevel.states;

/**
 * Implemented by intermediate models that capture source details during reverse rendering which the intermediate
 * representation does not carry. The snapshot is kept in the payload and never shown to the LLM.
 */
public interface ReverseRenderSnapshotProvider<T> {
    T getReverseRenderSnapshot();
}
