package com.p2picks.app.users;

import com.p2picks.app.common.Usernames;
import com.p2picks.app.common.JsonBodies;
import static com.p2picks.app.common.ApiErrors.error;

import com.p2picks.app.common.RetryKey;
import com.p2picks.app.common.ApiErrors;
import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.common.AbusiveLanguage;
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
        var body = JsonBodies.read(input, ProfileBody.class);
        if (body.username() == null && body.hue() == null) throw new JsonBodies.Unreadable();
        String username = body.username() == null ? null : Usernames.normalize(body.username());
        Integer hue = body.hue();
        if (hue != null && (hue < 1 || hue > 5)) return ApiErrors.unreadable();
        if (username != null) {
            var problem = Usernames.problem(username);
            if (problem.isPresent()) return error(400, "bad_request", problem.get());
        }
        if (AbusiveLanguage.contains(username)) return error(400, "abusive_language", AbusiveLanguage.MESSAGE);
        var result = profiles.update(jwt, new UserProfileService.Changes(username, hue), key);
        return ResponseEntity.ok().body(result.profile());
    }

    /** Either or both; a field left out stays as it is. */
    record ProfileBody(String username, Integer hue) {}
}
