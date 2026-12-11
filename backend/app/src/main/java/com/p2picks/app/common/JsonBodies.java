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
 * alike, no nulls inside lists, and no type coercion ({@code "5"} or {@code 5.0} isn't a count, {@code 1} isn't a
 * flag or a text). Anything else throws {@link Unreadable}, a 400 the handlers answer, so callers don't catch it.
 * Rules the types can't say stay in the record's own constructor: one that throws {@link IllegalArgumentException}
 * is unreadable too, and one that throws a {@link Refusal} (a player's mistake, with its message) is passed on.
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

    /** A body only a broken or stale client sends: 400 {@code bad_request}, "That request couldn't be read". */
    public static final class Unreadable extends Refusal {
        public Unreadable() {
            super(400, "bad_request", ApiErrors.UNREADABLE);
        }
    }

    /** A UUID written the canonical way (any case), as ids in bodies are; anything else is unreadable. */
    public static java.util.UUID uuid(String value) {
        try {
            java.util.UUID parsed = java.util.UUID.fromString(value);
            if (parsed.toString().equalsIgnoreCase(value)) return parsed;
        } catch (IllegalArgumentException | NullPointerException invalid) {
            // unreadable, below
        }
        throw new Unreadable();
    }

    public static <T> T read(JsonNode body, Class<T> type) {
        if (body == null || !body.isObject()) throw new Unreadable();
        T value;
        try {
            value = STRICT.treeToValue(body, type);
        } catch (JsonProcessingException | IllegalArgumentException invalid) {
            // A record constructor's own refusal says what the player can fix; anything else (Jackson's message names
            // classes and fields) never reaches a response.
            for (Throwable cause = invalid; cause != null; cause = cause.getCause()) {
                if (cause instanceof Refusal refusal) throw refusal;
            }
            throw new Unreadable();
        }
        if (type.isRecord()) {
            for (RecordComponent field : type.getRecordComponents()) {
                JsonProperty property = field.getAccessor().getAnnotation(JsonProperty.class);
                if (property == null || !property.required()) continue;
                String name = property.value().isEmpty() ? field.getName() : property.value();
                try {
                    Method accessor = field.getAccessor();
                    accessor.setAccessible(true); // body records are package-private, as Jackson reads them
                    if (!body.has(name) || accessor.invoke(value) == null) throw new Unreadable();
                } catch (ReflectiveOperationException unreadable) {
                    throw new IllegalStateException(unreadable);
                }
            }
        }
        return value;
    }
}
