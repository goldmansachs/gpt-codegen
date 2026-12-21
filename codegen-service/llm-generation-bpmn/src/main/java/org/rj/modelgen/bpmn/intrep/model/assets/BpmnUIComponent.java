package org.rj.modelgen.bpmn.intrep.model.assets;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;

import java.io.IOException;

public class BpmnUIComponent {

    private String id;

    @JsonSerialize(using = RawJsonSerializer.class)
    @JsonDeserialize(using = RawJsonDeserializer.class)
    private String content;

    public BpmnUIComponent() {
    }

    public BpmnUIComponent(String id, String content) {
        this.id = id;
        this.content = content;
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }

    /** Writes the content as raw JSON; a form without content (nothing was generated for it) is written as null, not as nothing, which would make the whole document invalid. */
    static class RawJsonSerializer extends JsonSerializer<String> {
        @Override
        public void serialize(String value, JsonGenerator generator, SerializerProvider provider) throws IOException {
            generator.writeRawValue(value.isBlank() ? "null" : value);
        }

        @Override
        public boolean isEmpty(SerializerProvider provider, String value) {
            return false;
        }
    }

    /**
     * Deserializes a JSON object/value back into its raw string representation,
     * paired with {@link RawJsonSerializer}, which serializes the string as raw JSON.
     */
    static class RawJsonDeserializer extends JsonDeserializer<String> {
        @Override
        public String deserialize(JsonParser p, DeserializationContext ctxt) throws IOException {
            return p.readValueAsTree().toString();
        }
    }
}
