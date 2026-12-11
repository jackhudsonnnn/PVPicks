package com.p2picks.app.common;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.type.LogicalType;
import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;

/**
 * Reads a request body into a record, strictly: no unknown fields, every {@code required} field present and not null
 * (a {@link JsonNode} field holds a JSON null as {@code NullNode}, so it may opt into one), other fields absent or null
 * alike, no nulls inside lists, and no type coercion ({@code "5"} or {@code 5.0} isn't a count, {@code 1} isn't a flag or a text). Anything else is an
 * {@link IllegalArgumentException}, which callers answer as a 400. Rules the types can't say stay in the record's
 * own constructor.
 */
public final class JsonBodies {
    private static final ObjectMapper STRICT = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
                    DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES,
                    DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
                    DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            // Each type takes only its own JSON shape; a whole number is still a fine decimal.
            .withCoercionConfig(LogicalType.Textual, config -> config
                    .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail))
            .withCoercionConfig(LogicalType.Boolean, config -> config
                    .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.String, CoercionAction.Fail))
            .withCoercionConfig(LogicalType.Integer, config -> config
                    .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.String, CoercionAction.Fail))
            .withCoercionConfig(LogicalType.Float, config -> config
                    .setCoercion(CoercionInputShape.String, CoercionAction.Fail))
            .withCoercionConfigDefaults(config -> config
                    .setCoercion(CoercionInputShape.EmptyString, CoercionAction.Fail))
            .defaultSetterInfo(JsonSetter.Value.construct(Nulls.DEFAULT, Nulls.FAIL))
            .build();

    private JsonBodies() {}

    public static <T> T read(JsonNode body, Class<T> type) {
        if (body == null || !body.isObject()) throw new IllegalArgumentException("A JSON object is required");
        T value;
        try {
            value = STRICT.treeToValue(body, type);
        } catch (JsonProcessingException | IllegalArgumentException invalid) {
            // Jackson's message names classes and fields: it stays in the cause, never in a response.
            throw new IllegalArgumentException("Invalid request body", invalid);
        }
        if (type.isRecord()) {
            for (RecordComponent field : type.getRecordComponents()) {
                JsonProperty property = field.getAccessor().getAnnotation(JsonProperty.class);
                if (property == null || !property.required()) continue;
                String name = property.value().isEmpty() ? field.getName() : property.value();
                try {
                    Method accessor = field.getAccessor();
                    accessor.setAccessible(true); // body records are package-private, as Jackson reads them
                    if (!body.has(name) || accessor.invoke(value) == null) {
                        throw new IllegalArgumentException(name + " is required");
                    }
                } catch (ReflectiveOperationException unreadable) {
                    throw new IllegalStateException(unreadable);
                }
            }
        }
        return value;
    }
}
