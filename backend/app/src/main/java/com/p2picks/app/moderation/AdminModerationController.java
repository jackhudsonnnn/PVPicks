package com.p2picks.app.moderation;

import com.p2picks.app.common.WriteOutcome;
import com.p2picks.app.common.ApiErrors;
import static com.p2picks.app.common.ApiErrors.error;

import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The admin moderation queue and people list. `/admin/**` is admin-only (SessionSecurity). */
@RestController
class AdminModerationController {
    private final ModerationService moderation;

    AdminModerationController(ModerationService moderation) {
        this.moderation = moderation;
    }

    @GetMapping("/admin/reports")
    ResponseEntity<?> reports(@RequestParam(defaultValue = "open") String status,
            @RequestParam(required = false) String cursor) {
        if (!status.equals("open") && !status.equals("all")) return error(400, "bad_request", "status is open or all.");
        return page(() -> moderation.reports(status.equals("all"), cursor));
    }

    @GetMapping("/admin/users/flagged")
    ResponseEntity<?> flagged(@RequestParam(required = false) String cursor,
            @RequestParam(required = false) String q) {
        if (q != null && q.length() > 15) return error(400, "bad_request", "Search up to 15 characters.");
        return page(() -> moderation.flagged(cursor, q));
    }

    /** A page as {items, nextCursor}; a cursor that isn't ours is a 400. */
    private static ResponseEntity<?> page(Supplier<ModerationService.Page<?>> read) {
        try {
            ModerationService.Page<?> page = read.get();
            Map<String, Object> body = new java.util.LinkedHashMap<>();
            body.put("items", page.items());
            body.put("nextCursor", page.nextCursor());
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
        } catch (IllegalArgumentException | java.time.format.DateTimeParseException invalid) {
            return ApiErrors.badCursor();
        }
    }

    @PostMapping("/admin/reports/{reportId}/dismiss")
    ResponseEntity<?> dismiss(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID reportId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return respond(key, () -> moderation.dismiss(jwt, reportId, key), null);
    }

    @PostMapping("/admin/reports/{reportId}/strike")
    ResponseEntity<?> strike(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID reportId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        ModerationService.StrikeResult[] result = new ModerationService.StrikeResult[1];
        return respond(key, () -> {
            result[0] = moderation.strike(jwt, reportId, key);
            return result[0].outcome();
        }, () -> Map.of("strikes", result[0].strikes(), "frozen", result[0].frozen()));
    }

    @PostMapping("/admin/users/{userId}/unfreeze")
    ResponseEntity<?> unfreeze(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID userId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return respond(key, () -> moderation.unfreeze(jwt, userId, key), null);
    }

    @PostMapping("/admin/users/{userId}/clear-strikes")
    ResponseEntity<?> clearStrikes(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID userId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return respond(key, () -> moderation.clearStrikes(jwt, userId, key), null);
    }

    private ResponseEntity<?> respond(String key, Supplier<WriteOutcome> action, Supplier<Object> body) {
        if (key == null || key.isBlank()) return ApiErrors.badKey();
        try {
            WriteOutcome outcome = action.get();
            if (!outcome.succeeded()) return outcome.error("That report or player isn't here anymore.");
            return outcome == WriteOutcome.DONE && body != null
                    ? ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body.get())
                    : ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
        } catch (IllegalArgumentException invalid) {
            return ApiErrors.badKey();
        }
    }
}
