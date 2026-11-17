package org.rj.modelgen.bpmn.intrep.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import org.camunda.bpm.model.bpmn.instance.CompletionCondition;
import org.camunda.bpm.model.bpmn.instance.LoopCharacteristics;
import org.camunda.bpm.model.bpmn.instance.MultiInstanceLoopCharacteristics;
import org.camunda.bpm.model.xml.instance.DomElement;

import java.util.Objects;
import java.util.Optional;

import static org.camunda.bpm.model.bpmn.impl.BpmnModelConstants.ACTIVITI_NS;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.MultiInstanceConstants.MULTI_INSTANCE_COLLECTION;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.MultiInstanceConstants.MULTI_INSTANCE_DISPLAY_LABEL;
import static org.rj.modelgen.bpmn.generation.BpmnConstants.MultiInstanceConstants.MULTI_INSTANCE_ELEMENT_VARIABLE;
import static org.rj.modelgen.bpmn.intrep.model.common.ElementNodeSharedUtils.extractAttributeValue;

@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonPropertyOrder({"list", "itemInList", "itemLabel", "completionCondition", "loopCardinality", "sequential"})
public class IterationConfig {

    private String list;
    private String itemInList;
    private String itemLabel;
    private String completionCondition;
    private String loopCardinality;
    private Boolean sequential;

    public IterationConfig() {
    }

    public IterationConfig(String list, String itemInList, String itemLabel) {
        this.list = list;
        this.itemInList = itemInList;
        this.itemLabel = itemLabel;
    }

    public String getList() {
        return list;
    }

    public void setList(String list) {
        this.list = list;
    }

    public String getItemInList() {
        return itemInList;
    }

    public void setItemInList(String itemInList) {
        this.itemInList = itemInList;
    }

    public String getItemLabel() {
        return itemLabel;
    }

    public void setItemLabel(String itemLabel) {
        this.itemLabel = itemLabel;
    }

    public String getCompletionCondition() {
        return completionCondition;
    }

    public void setCompletionCondition(String completionCondition) {
        this.completionCondition = completionCondition;
    }

    /** Number of instances, as a number or an expression; an alternative to iterating over a list. */
    public String getLoopCardinality() {
        return loopCardinality;
    }

    public void setLoopCardinality(String loopCardinality) {
        this.loopCardinality = loopCardinality;
    }

    /** True to run the instances one after another; absent or false runs them in parallel. */
    public Boolean getSequential() {
        return sequential;
    }

    public void setSequential(Boolean sequential) {
        this.sequential = sequential;
    }

    @JsonIgnore
    public boolean isConfigured() {
        return (list != null && !list.isBlank() && itemInList != null && !itemInList.isBlank())
                || (loopCardinality != null && !loopCardinality.isBlank());
    }

    public static Optional<IterationConfig> extractFrom(LoopCharacteristics loop, String namespace) {
        if (!(loop instanceof MultiInstanceLoopCharacteristics miLoop)) return Optional.empty();

        DomElement miDom = miLoop.getDomElement();
        IterationConfig config = new IterationConfig();
        config.setList(extractAttributeValue(miDom, ACTIVITI_NS, MULTI_INSTANCE_COLLECTION));
        config.setItemInList(extractAttributeValue(miDom, ACTIVITI_NS, MULTI_INSTANCE_ELEMENT_VARIABLE));
        config.setItemLabel(extractAttributeValue(miDom, namespace, MULTI_INSTANCE_DISPLAY_LABEL));

        CompletionCondition cc = miLoop.getCompletionCondition();
        if (cc != null) {
            String ccText = cc.getRawTextContent();
            if (ccText != null && !ccText.isBlank()) config.setCompletionCondition(ccText);
        }
        if (miLoop.getLoopCardinality() != null) {
            String cardinality = miLoop.getLoopCardinality().getRawTextContent();
            if (cardinality != null && !cardinality.isBlank()) config.setLoopCardinality(cardinality);
        }
        if (miLoop.isSequential()) config.setSequential(true);

        return config.isConfigured() ? Optional.of(config) : Optional.empty();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        IterationConfig that = (IterationConfig) o;
        return Objects.equals(list, that.list) &&
                Objects.equals(itemInList, that.itemInList) &&
                Objects.equals(itemLabel, that.itemLabel) &&
                Objects.equals(completionCondition, that.completionCondition) &&
                Objects.equals(loopCardinality, that.loopCardinality) &&
                Objects.equals(sequential, that.sequential);
    }

    @Override
    public int hashCode() {
        return Objects.hash(list, itemInList, itemLabel, completionCondition, loopCardinality, sequential);
    }
}

