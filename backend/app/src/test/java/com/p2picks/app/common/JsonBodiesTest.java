package com.p2picks.app.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class JsonBodiesTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    record Body(@JsonProperty(required = true) String name, @JsonProperty(required = true) long count,
            @JsonProperty(required = true) boolean flag, Boolean optional, BigDecimal line, List<String> tags,
            JsonNode rules) {}

    private static JsonNode tree(String json) throws Exception {
        return JSON.readTree(json);
    }

    @Test
    void readsAWellTypedBody() throws Exception {
        Body body = JsonBodies.read(tree("""
                {"name":"a","count":5,"flag":true,"line":47.5,"tags":["x"],"rules":{"k":1}}
                """), Body.class);
        assertThat(body.count()).isEqualTo(5);
        assertThat(body.optional()).isNull();
        assertThat(JsonBodies.read(tree("{\"name\":\"a\",\"count\":5,\"flag\":true,\"optional\":null}"), Body.class)
                .optional()).as("an optional field may be null").isNull();
        assertThat(body.line()).isEqualByComparingTo("47.5");
        assertThat(JsonBodies.read(tree("{\"name\":\"a\",\"count\":5,\"flag\":true,\"line\":30}"), Body.class).line())
                .as("a whole number is a decimal").isEqualByComparingTo("30");
        assertThat(body.rules().path("k").asInt()).isEqualTo(1);
    }

    record Nullable(@JsonProperty(required = true) JsonNode value) {}

    @Test
    void aRequiredJsonNodeFieldMayHoldAnExplicitNull() throws Exception {
        assertThat(JsonBodies.read(tree("{\"value\":null}"), Nullable.class).value().isNull()).isTrue();
        assertThat(JsonBodies.read(tree("{\"value\":\"x\"}"), Nullable.class).value().asText()).isEqualTo("x");
        assertThatThrownBy(() -> JsonBodies.read(tree("{}"), Nullable.class))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void refusesUnknownMissingNullAndCoercedFields() throws Exception {
        List<String> accepted = new ArrayList<>();
        for (String bad : List.of(
                "{\"name\":\"a\",\"count\":5,\"flag\":true,\"extra\":1}",
                "{\"name\":\"a\",\"flag\":true}",
                "{\"name\":\"a\",\"count\":null,\"flag\":true}",
                "{\"name\":null,\"count\":5,\"flag\":true}",
                "{\"name\":\"a\",\"count\":5.0,\"flag\":true}",
                "{\"name\":\"a\",\"count\":\"5\",\"flag\":true}",
                "{\"name\":\"a\",\"count\":5,\"flag\":1}",
                "{\"name\":\"a\",\"count\":5,\"flag\":\"true\"}",
                "{\"name\":5,\"count\":5,\"flag\":true}",
                "{\"name\":\"a\",\"count\":5,\"flag\":true,\"tags\":[1]}",
                "{\"name\":\"a\",\"count\":5,\"flag\":true,\"tags\":[null]}",
                "{\"name\":\"a\",\"count\":5,\"flag\":true,\"line\":\"47.5\"}",
                "{\"name\":\"a\",\"count\":99999999999999999999,\"flag\":true}",
                "[]")) {
            try {
                JsonBodies.read(tree(bad), Body.class);
                accepted.add(bad);
            } catch (IllegalArgumentException expected) {
                // refused, as it should be
            }
        }
        assertThat(accepted).as("accepted bodies").isEmpty();
    }
}
