package com.p2picks.app.users;

import static com.p2picks.app.common.ApiErrors.error;

import com.p2picks.app.common.ApiErrors;
import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.common.AbusiveLanguage;
import com.p2picks.app.common.IdempotencyGuard;
import com.p2picks.app.common.PostgresText;
import java.util.Locale;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
class UserProfileController {
    private final UserProfileService profiles;

    UserProfileController(UserProfileService profiles) {
        this.profiles = profiles;
    }

    @PatchMapping("/me/profile")
    ResponseEntity<?> update(@AuthenticationPrincipal Jwt jwt,
            @RequestHeader(value = "Idempotency-Key", required = false) String key, @RequestBody JsonNode input) {
        if (!IdempotencyGuard.validKey(key)) return ApiErrors.badKey();
        if (!input.isObject() || input.isEmpty() || input.size() > 2
                || input.has("username") && !input.get("username").isTextual()
                || input.has("hue") && (!input.get("hue").isIntegralNumber() || !input.get("hue").canConvertToInt())
                || input.size() != (input.has("username") ? 1 : 0) + (input.has("hue") ? 1 : 0)) {
            return ApiErrors.unreadable();
        }
        String username = input.has("username") ? PostgresText.trim(input.get("username").textValue())
                .toLowerCase(Locale.ROOT) : null;
        Integer hue = input.has("hue") ? input.get("hue").intValue() : null;
        if (username != null && !username.matches("[a-z0-9_]{3,15}")
                || hue != null && (hue < 1 || hue > 5)) {
            return ApiErrors.unreadable();
        }
        if (AbusiveLanguage.contains(username)) return error(400, "abusive_language", AbusiveLanguage.MESSAGE);
        var result = profiles.update(jwt, new UserProfileService.Changes(username, hue), key);
        if (!result.outcome().succeeded()) return result.outcome().error("Your account isn't here anymore.");
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result.profile());
    }
}
