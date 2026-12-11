package com.p2picks.app.chat;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.p2picks.app.common.JsonBodies;
import static com.p2picks.app.common.ApiErrors.error;

import com.p2picks.app.common.RetryKey;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ChatReadController {
    private final ChatReadService chat;

    ChatReadController(ChatReadService chat) {
        this.chat = chat;
    }

    @GetMapping("/tables/{tableId}/last-read")
    ResponseEntity<?> read(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId) {
        ChatReadService.ReadResult result = chat.read(jwt, tableId);
        if (!result.accessible()) return error(404, "not_found", "Table not found.");
        return ResponseEntity.ok().body(result.state());
    }

    @PutMapping("/tables/{tableId}/last-read")
    ResponseEntity<?> advance(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId,
            @RetryKey String key,
            @RequestBody JsonNode input) {
        chat.advance(jwt, tableId, JsonBodies.read(input, ReadBody.class).messageId(), key);
        return ResponseEntity.noContent().build();
    }

    /** The newest message read, as a canonical UUID. */
    record ReadBody(@JsonProperty(value = "messageId", required = true) String id) {
        UUID messageId() {
            return JsonBodies.uuid(id);
        }
    }
}
