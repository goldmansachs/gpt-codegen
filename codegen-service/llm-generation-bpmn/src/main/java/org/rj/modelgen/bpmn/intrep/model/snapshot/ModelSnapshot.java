package org.rj.modelgen.bpmn.intrep.model.snapshot;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@JsonIgnoreProperties(ignoreUnknown = true)
public class ModelSnapshot {
    private String definitionsXml;
    private List<String> rootElementsXml = new ArrayList<>();
    private List<String> collaborationArtifactsXml = new ArrayList<>();
    private List<String> processArtifactsXml = new ArrayList<>();
    private List<String> diagramArtifactsXml = new ArrayList<>();
    private Set<String> messageNames = new LinkedHashSet<>();
    private Map<String, String> messageIdsByName = new LinkedHashMap<>();
    private Map<String, String> errorIdsByCode = new LinkedHashMap<>();
    private Map<String, String> errorNamesByCode = new LinkedHashMap<>();
    private Set<String> codelessErrorIds = new LinkedHashSet<>();

    /** The source definitions element with its attributes only. */
    public String getDefinitionsXml() {
        return definitionsXml;
    }

    public void setDefinitionsXml(String definitionsXml) {
        this.definitionsXml = definitionsXml;
    }

    /** Root elements other than processes, messages, errors and diagrams (e.g. categories). */
    public List<String> getRootElementsXml() {
        return rootElementsXml;
    }

    public void setRootElementsXml(List<String> rootElementsXml) {
        this.rootElementsXml = rootElementsXml;
    }

    /** Artifacts on the collaboration other than participants (e.g. groups). */
    public List<String> getCollaborationArtifactsXml() {
        return collaborationArtifactsXml;
    }

    public void setCollaborationArtifactsXml(List<String> collaborationArtifactsXml) {
        this.collaborationArtifactsXml = collaborationArtifactsXml;
    }

    /** Artifacts inside the process (groups, text annotations, associations). */
    public List<String> getProcessArtifactsXml() {
        return processArtifactsXml;
    }

    public void setProcessArtifactsXml(List<String> processArtifactsXml) {
        this.processArtifactsXml = processArtifactsXml;
    }

    /** Diagram shapes and edges of the artifacts, which the layout restoration does not recreate. */
    public List<String> getDiagramArtifactsXml() {
        return diagramArtifactsXml;
    }

    public void setDiagramArtifactsXml(List<String> diagramArtifactsXml) {
        this.diagramArtifactsXml = diagramArtifactsXml;
    }

    public Set<String> getMessageNames() {
        return messageNames;
    }

    public void setMessageNames(Set<String> messageNames) {
        this.messageNames = messageNames;
    }

    // So a re-synthesized <bpmn:message> element reuses its original id instead of minting a duplicate.
    public Map<String, String> getMessageIdsByName() {
        return messageIdsByName;
    }

    public void setMessageIdsByName(Map<String, String> messageIdsByName) {
        this.messageIdsByName = messageIdsByName;
    }

    // So a re-synthesized <bpmn:error> element reuses its original id and name instead of minting new ones.
    public Map<String, String> getErrorIdsByCode() {
        return errorIdsByCode;
    }

    public void setErrorIdsByCode(Map<String, String> errorIdsByCode) {
        this.errorIdsByCode = errorIdsByCode;
    }

    public Map<String, String> getErrorNamesByCode() {
        return errorNamesByCode;
    }

    public void setErrorNamesByCode(Map<String, String> errorNamesByCode) {
        this.errorNamesByCode = errorNamesByCode;
    }

    // Errors the source declared without an errorCode, keyed in the maps above by their id (the code reverse render reports for them).
    public Set<String> getCodelessErrorIds() {
        return codelessErrorIds;
    }

    public void setCodelessErrorIds(Set<String> codelessErrorIds) {
        this.codelessErrorIds = codelessErrorIds;
    }
}
