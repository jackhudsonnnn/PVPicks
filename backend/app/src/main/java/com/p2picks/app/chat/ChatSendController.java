package com.p2picks.app.chat;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.p2picks.app.common.JsonBodies;
import static com.p2picks.app.common.ApiErrors.error;

import com.p2picks.app.common.RetryKey;
import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.common.AbusiveLanguage;
import com.p2picks.app.common.PostgresText;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ChatSendController {
    private final ChatSendService chat;
    private final GifCatalog gifs;

    ChatSendController(ChatSendService chat, GifCatalog gifs) {
        this.chat = chat;
        this.gifs = gifs;
    }

    @PostMapping("/tables/{tableId}/messages")
    ResponseEntity<?> send(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId,
            @RetryKey String key,
            @RequestBody JsonNode input) {
        ChatSendService.Submission submission = parse(input);
        if (submission.kind().equals("text")) {
            var problem = ChatForms.MESSAGE.problem(submission.content());
            if (problem.isPresent()) return error(400, "bad_request", problem.get());
            if (AbusiveLanguage.contains(submission.content())) {
                return error(400, "abusive_language", AbusiveLanguage.MESSAGE);
            }
        }
        ChatSendService.Result result = chat.send(jwt, tableId, key, submission);
        return ResponseEntity.status(201).body(result.message());
    }

    /** A text message ({@code text}) or a GIF from the library ({@code gifId}): exactly the one its kind names. */
    record SendBody(@JsonProperty(required = true) String kind, String text, String gifId) {}

    private ChatSendService.Submission parse(JsonNode input) {
        var body = JsonBodies.read(input, SendBody.class);
        if (body.kind().equals("text") && body.text() != null && body.gifId() == null) {
            String text = PostgresText.trim(body.text());
            if (PostgresText.valid(text)) return new ChatSendService.Submission("text", text);
        } else if (body.kind().equals("gif") && body.gifId() != null && body.text() == null
                && gifs.contains(body.gifId())) {
            return new ChatSendService.Submission("gif", body.gifId());
        }
        throw new JsonBodies.Unreadable();
    }
}
