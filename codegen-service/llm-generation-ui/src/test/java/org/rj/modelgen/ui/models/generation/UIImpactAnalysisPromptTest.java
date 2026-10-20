package org.rj.modelgen.ui.models.generation;

import org.junit.jupiter.api.Test;
import org.rj.modelgen.llm.prompt.PromptSubstitution;
import org.rj.modelgen.ui.models.generation.data.UIGenerationModelInputPayload;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class UIImpactAnalysisPromptTest {

    private static final String EXTERNAL_DATA_CAPABILITY = "- **External Data**:";
    private static final String COPILOT_SCOPE_RULE = "so it needs no component id of its own";
    private static final String EXISTING_MODEL =
            "{\"version\":\"v0.9\",\"updateComponents\":{\"surfaceId\":\"s\",\"components\":[]}}";

    private static String render(String externalDataSupported, String existingModel) {
        final List<PromptSubstitution> substitutions = new ArrayList<>(List.of(
                new PromptSubstitution("request", "Show the department returned by the employee API"),
                new PromptSubstitution("SCHEMA_CONTENT", "{}")));
        if (externalDataSupported != null) {
            substitutions.add(new PromptSubstitution(UIGenerationModelInputPayload.EXTERNAL_DATA_SUPPORTED, externalDataSupported));
        }
        if (existingModel != null) {
            substitutions.add(new PromptSubstitution(UIGenerationModelInputPayload.ORIGINAL_A2UI_JSONL, existingModel));
        }

        return new UIGenerationPromptGenerator()
                .getPrompt(UIGenerationModelPromptType.ImpactAnalysis, substitutions)
                .orElseThrow(() -> new AssertionError("impact analysis prompt not registered"));
    }

    @Test
    void externalDataIsNotOfferedUnlessTheConsumerSupportsIt() {
        assertFalse(render(null, null).contains(EXTERNAL_DATA_CAPABILITY));
        assertFalse(render("false", EXISTING_MODEL).contains(EXTERNAL_DATA_CAPABILITY));
    }

    @Test
    void initialGeneration_treatsAnApiRequestAsANewUi() {
        String prompt = render("true", null);

        int interpretation = prompt.indexOf("- **UI Interpretation & Analysis**");
        assertTrue(prompt.indexOf(EXTERNAL_DATA_CAPABILITY) > interpretation && interpretation >= 0);
        assertTrue(prompt.contains("It calls for a new UI to be generated."));
        assertTrue(prompt.contains("each endpoint URL character for character"));
        assertFalse(prompt.contains(COPILOT_SCOPE_RULE));
    }

    @Test
    void copilotEdit_treatsAnApiRequestAsAChange() {
        String prompt = render("true", EXISTING_MODEL);

        assertTrue(prompt.contains("It calls for a change to the UI."));
        assertTrue(prompt.contains(COPILOT_SCOPE_RULE));
    }
}
