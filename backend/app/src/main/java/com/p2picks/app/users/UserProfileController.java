package com.p2picks.app.users;

import static com.p2picks.app.common.ApiErrors.error;

import com.p2picks.app.common.RetryKey;
import com.p2picks.app.common.ApiErrors;
import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.common.AbusiveLanguage;
import com.p2picks.app.common.PostgresText;
import java.util.Locale;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class UserProfileController {
    private final UserProfileService profiles;

    UserProfileController(UserProfileService profiles) {
        this.profiles = profiles;
    }

    @PatchMapping("/me/profile")
    ResponseEntity<?> update(@AuthenticationPrincipal Jwt jwt,
            @RetryKey String key, @RequestBody JsonNode input) {
        if (!input.isObject() || input.isEmpty() || input.size() > 2
                || input.has("username") && !input.get("username").isTextual()
                || input.has("hue") && (!input.get("hue").isIntegralNumber() || !input.get("hue").canConvertToInt())
                || input.size() != (input.has("username") ? 1 : 0) + (input.has("hue") ? 1 : 0)) {
            return ApiErrors.unreadable();
        }
        String username = input.has("username") ? PostgresText.trim(input.get("username").textValue())
                .toLowerCase(Locale.ROOT) : null;
        Integer hue = input.has("hue") ? input.get("hue").intValue() : null;
        if (hue != null && (hue < 1 || hue > 5)) return ApiErrors.unreadable();
        if (username != null) {
            var problem = UserForms.USERNAME.problem(username);
            if (problem.isPresent()) return error(400, "bad_request", problem.get());
        }
        if (AbusiveLanguage.contains(username)) return error(400, "abusive_language", AbusiveLanguage.MESSAGE);
        var result = profiles.update(jwt, new UserProfileService.Changes(username, hue), key);
        return ResponseEntity.ok().body(result.profile());
    }
}
