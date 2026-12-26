package com.p2picks.app.betbox;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Both models through OpenRouter, one key ({@code PVPICKS_OPENROUTER_API_KEY}): Jev (TypeSafe) by the Decisions API,
 * and the wording model by the chat API with a strict JSON schema, asking only for providers that don't collect
 * prompts. The wording call retries once on a busy or failed answer, and an empty answer goes to a fallback model
 * from another vendor. Without a key nothing is called and the bet box says typing isn't available.
 */
@Component
class OpenRouterModels implements BetBoxModels {
    private static final Logger log = LoggerFactory.getLogger(OpenRouterModels.class);
    /** The most of a response read: answers are a few kilobytes. */
    private static final int MAX_RESPONSE_BYTES = 256 * 1024;

    private final String apiKey;
    private final String baseUrl;
    private final String jevModel;
    private final List<String> wordingModels;
    private final ObjectMapper json;
    private final RestClient http;

    OpenRouterModels(@Value("${pvpicks.bet-box.api-key:}") String apiKey,
            @Value("${pvpicks.bet-box.base-url:https://openrouter.ai/api/v1}") String baseUrl,
            @Value("${pvpicks.bet-box.jev-model:typesafe/jev-1.14}") String jevModel,
            @Value("${pvpicks.bet-box.wording-model:deepseek/deepseek-v3.2}") String wordingModel,
            @Value("${pvpicks.bet-box.wording-fallback-model:mistralai/mistral-small-3.2-24b-instruct}")
            String wordingFallback,
            ObjectMapper json) {
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.baseUrl = baseUrl;
        this.jevModel = jevModel;
        this.wordingModels = wordingFallback == null || wordingFallback.isBlank() || wordingFallback.equals(wordingModel)
                ? List.of(wordingModel) : List.of(wordingModel, wordingFallback);
        this.json = json;
        JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
        requests.setReadTimeout(Duration.ofSeconds(15));
        this.http = RestClient.builder().requestFactory(requests).build();
    }

    @Override
    public boolean configured() {
        return !apiKey.isEmpty();
    }

    @Override
    public Map<String, Answer> decide(String state, Map<String, Question> questions) throws Unavailable {
        if (!configured()) throw new Unavailable("No OpenRouter API key is configured");
        ObjectNode body = json.createObjectNode();
        body.put("model", jevModel);
        body.put("state", state);
        ObjectNode asked = body.putObject("questions");
        questions.forEach((id, question) -> {
            ObjectNode q = asked.putObject(id);
            q.put("type", question.type());
            if (question.instructions() != null) q.put("instructions", question.instructions());
            if (question.criteria() != null) {
                ObjectNode criteria = q.putObject("criteria");
                question.criteria().forEach(criteria::put);
            }
        });
        JsonNode answers = post("/decisions", body, "Jev").path("answers");
        Map<String, Answer> out = new LinkedHashMap<>();
        questions.keySet().forEach(id -> out.put(id, answer(answers.path(id))));
        return out;
    }

    static Answer answer(JsonNode node) {
        if (node.isMissingNode() || node.isNull()) return Answer.NONE;
        Map<String, Double> probabilities = new LinkedHashMap<>();
        node.path("probabilities").properties().forEach(entry -> probabilities.put(entry.getKey(),
                entry.getValue().asDouble(0)));
        String choice = node.hasNonNull("choice") ? node.get("choice").asText() : null;
        return new Answer(choice, probabilities, node.path("confidence").asDouble(0), node.path("noul").asDouble(0),
                "refusal".equals(node.path("type").asText()));
    }

    @Override
    public Optional<Wording> word(String message) throws Unavailable {
        if (!configured()) throw new Unavailable("No OpenRouter API key is configured");
        Unavailable last = null;
        for (String model : wordingModels) {
            for (int attempt = 0; attempt < 2; attempt++) {
                try {
                    Optional<Wording> wording = wordingFrom(post("/chat/completions", wordingRequest(model, message),
                            model));
                    if (wording.isPresent()) return wording;
                    break;   // an empty answer: the fallback model may do better
                } catch (Unavailable failed) {
                    last = failed;
                }
            }
        }
        if (last != null) throw last;
        return Optional.empty();
    }

    private ObjectNode wordingRequest(String model, String message) {
        ObjectNode body = json.createObjectNode();
        body.put("model", model);
        body.put("temperature", 0);
        body.put("max_tokens", 300);
        ArrayNode messages = body.putArray("messages");
        messages.addObject().put("role", "system").put("content", """
                Turn the user's message into a custom question for a friendly points bet among friends (points have \
                no cash value). Write a short, neutral question ending in "?" about exactly what they described, \
                and its options: the answers they named, or ["Yes", "No"] for a yes/no question. Only what they \
                said; null when it's unclear. Never add a stake, a deadline or anything they didn't say.""");
        messages.addObject().put("role", "user").put("content", message);
        ObjectNode schema = json.createObjectNode();
        schema.put("type", "object");
        schema.put("additionalProperties", false);
        ObjectNode properties = schema.putObject("properties");
        properties.putObject("question").putArray("type").add("string").add("null");
        ObjectNode choices = properties.putObject("choices");
        choices.putArray("type").add("array").add("null");
        choices.putObject("items").put("type", "string");
        schema.putArray("required").add("question").add("choices");
        ObjectNode format = body.putObject("response_format");
        format.put("type", "json_schema");
        ObjectNode spec = format.putObject("json_schema");
        spec.put("name", "custom_question");
        spec.put("strict", true);
        spec.set("schema", schema);
        ObjectNode provider = body.putObject("provider");
        provider.put("data_collection", "deny");
        provider.put("require_parameters", true);
        provider.put("sort", "latency");
        return body;
    }

    private Optional<Wording> wordingFrom(JsonNode response) {
        String content = response.path("choices").path(0).path("message").path("content").asText("");
        JsonNode parsed;
        try {
            parsed = json.readTree(content);
        } catch (com.fasterxml.jackson.core.JsonProcessingException unreadable) {
            return Optional.empty();
        }
        String question = parsed.path("question").isTextual() ? parsed.get("question").asText().trim() : "";
        List<String> choices = new ArrayList<>();
        parsed.path("choices").forEach(choice -> {
            if (choice.isTextual() && !choice.asText().isBlank()) choices.add(choice.asText().trim());
        });
        if (question.isEmpty() && choices.isEmpty()) return Optional.empty();
        return Optional.of(new Wording(question.isEmpty() ? null : question, choices.isEmpty() ? null : choices));
    }

    private JsonNode post(String path, ObjectNode body, String model) throws Unavailable {
        try {
            Reply reply = http.post().uri(baseUrl + path).contentType(MediaType.APPLICATION_JSON)
                    .header("Authorization", "Bearer " + apiKey).header("X-Title", "P2Picks bet box")
                    .body(json.writeValueAsBytes(body))
                    .exchange((request, response) -> read(response), false);
            if (reply.status() >= 400) {
                log.warn("Bet box model {} answered {}", model, reply.status());
                throw new Unavailable(model + " answered " + reply.status());
            }
            if (reply.body().length == 0 || reply.body().length > MAX_RESPONSE_BYTES) {
                throw new Unavailable(model + " answered unusably");
            }
            return json.readTree(reply.body());
        } catch (RestClientException | IOException failed) {
            log.warn("Bet box model {} unreachable: {}", model, failed.getClass().getSimpleName());
            throw new Unavailable(model + " unreachable", failed);
        }
    }

    private record Reply(int status, byte[] body) {}

    /**
     * Reads at most one byte past the limit, then closes the stream, which drops the connection: a huge or endless
     * reply never fills memory. (Letting Spring close the response would read it to the end first.)
     */
    private static Reply read(ClientHttpResponse response) throws IOException {
        try (InputStream body = response.getBody()) {
            boolean failed = response.getStatusCode().isError();
            return new Reply(response.getStatusCode().value(), body.readNBytes(failed ? 0 : MAX_RESPONSE_BYTES + 1));
        }
    }
}
