package org.rj.modelgen.bpmn.intrep.model.assets;

public class BpmnGeneratedTest {

    private String featureFile;
    private boolean bestEffortDraft;

    public BpmnGeneratedTest() {
    }

    public BpmnGeneratedTest(String featureFile, boolean bestEffortDraft) {
        this.featureFile = featureFile;
        this.bestEffortDraft = bestEffortDraft;
    }

    public String getFeatureFile() {
        return featureFile;
    }

    public void setFeatureFile(String featureFile) {
        this.featureFile = featureFile;
    }

    public boolean isBestEffortDraft() {
        return bestEffortDraft;
    }

    public void setBestEffortDraft(boolean bestEffortDraft) {
        this.bestEffortDraft = bestEffortDraft;
    }
}

