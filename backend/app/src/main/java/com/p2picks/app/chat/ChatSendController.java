package com.p2picks.app.chat;

import static com.p2picks.app.common.ApiErrors.error;

import com.p2picks.app.common.ApiErrors;
import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.common.AbusiveLanguage;
import com.p2picks.app.common.IdempotencyGuard;
import com.p2picks.app.common.PostgresText;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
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
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestBody JsonNode input) {
        if (!IdempotencyGuard.validKey(key)) return ApiErrors.badKey();
        ChatSendService.Submission submission = parse(input);
        if (submission == null) return ApiErrors.unreadable();
        if (submission.kind().equals("text") && AbusiveLanguage.contains(submission.content())) {
            return error(400, "abusive_language", AbusiveLanguage.MESSAGE);
        }
        ChatSendService.Result result = chat.send(jwt, tableId, key, submission);
        if (!result.outcome().succeeded()) {
            return result.outcome().error("Table or message not found.", "The host has turned off chat for you at this table.");
        }
        return ResponseEntity.status(201).cacheControl(CacheControl.noStore()).body(result.message());
    }

    private ChatSendService.Submission parse(JsonNode input) {
        if (!input.isObject() || input.size() != 2 || !input.path("kind").isTextual()) return null;
        String kind = input.path("kind").textValue();
        if (kind.equals("text") && input.path("text").isTextual()) {
            String text = PostgresText.trim(input.path("text").textValue());
            if (!text.isEmpty() && PostgresText.valid(text) && text.codePointCount(0, text.length()) <= 2000) {
                return new ChatSendService.Submission(kind, text);
            }
        } else if (kind.equals("gif") && input.path("gifId").isTextual()
                && gifs.contains(input.path("gifId").textValue())) {
            return new ChatSendService.Submission(kind, input.path("gifId").textValue());
        }
        return null;
    }
}
