package io.mdse.ui;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.PropertyAccessor;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.annotation.JsonPOJOBuilder;
import com.fasterxml.jackson.databind.introspect.AnnotatedClass;
import com.fasterxml.jackson.databind.introspect.JacksonAnnotationIntrospector;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.mdse.metadata.schema.TableSchema;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

@Converter
public class TableSchemaJsonConverter implements AttributeConverter<TableSchema, String> {
    
    /** Stores the fields only, because the getters also work out things such as the qualified name. */
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .setAnnotationIntrospector(new LombokBuilders())
            .setVisibility(PropertyAccessor.ALL, JsonAutoDetect.Visibility.NONE)
            .setVisibility(PropertyAccessor.FIELD, JsonAutoDetect.Visibility.ANY)
            .setVisibility(PropertyAccessor.SETTER, JsonAutoDetect.Visibility.PUBLIC_ONLY)
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    
    @Override
    public String convertToDatabaseColumn(TableSchema schema) {
        try {
            return schema == null ? null : MAPPER.writeValueAsString(schema);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not store the design of a table", e);
        }
    }
    
    @Override
    public TableSchema convertToEntityAttribute(String json) {
        try {
            return json == null || json.isBlank() ? null : MAPPER.readValue(json, TableSchema.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not read the design of a table", e);
        }
    }
    
    /** Reads the schema classes, which can't be changed once made, with the builders that Lombok gives them. */
    private static class LombokBuilders extends JacksonAnnotationIntrospector {
        
        @Override
        public Class<?> findPOJOBuilder(AnnotatedClass type) {
            for (Class<?> nested : type.getRawType().getDeclaredClasses()) {
                if (nested.getSimpleName().equals(type.getRawType().getSimpleName() + "Builder")) {
                    return nested;
                }
            }
            return super.findPOJOBuilder(type);
        }
        
        @Override
        public JsonPOJOBuilder.Value findPOJOBuilderConfig(AnnotatedClass builder) {
            return new JsonPOJOBuilder.Value("build", "");
        }
    }
}
