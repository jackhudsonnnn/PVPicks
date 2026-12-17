package com.p2picks.app.accounts;

import static com.p2picks.app.common.ApiErrors.error;

import com.p2picks.app.common.ApiErrors;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The admin's player accounts: list them and delete one. {@code /admin/**} is admin-only (SessionSecurity).
 */
@RestController
class AdminPlayerController {
    private final AdminPlayers players;
    private final AccountDeletionService deletion;

    AdminPlayerController(AdminPlayers players, AccountDeletionService deletion) {
        this.players = players;
        this.deletion = deletion;
    }

    @GetMapping("/admin/players")
    ResponseEntity<?> list(@RequestParam(required = false) String cursor,
            @RequestParam(required = false) String q) {
        if (q != null && q.length() > 15) return error(400, "bad_request", "Search up to 15 characters.");
        try {
            AdminPlayers.Page page = players.players(cursor, q);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("items", page.items());
            body.put("nextCursor", page.nextCursor());
            return ResponseEntity.ok().body(body);
        } catch (IllegalArgumentException | java.time.format.DateTimeParseException invalid) {
            return ApiErrors.badCursor();
        }
    }

    /**
     * Deletes a player outright, square or not: their open bets wash for everyone at those tables (domain rules,
     * "Admin account deletion"). The admin UI warns about that first. The body reports how many bets washed.
     */
    @DeleteMapping("/admin/players/{playerId}")
    ResponseEntity<?> delete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID playerId) {
        AccountDeletionService.AdminResult result = deletion.deleteByAdmin(jwt, playerId);
        return ResponseEntity.ok().body(Map.of("washedBets", result.washedBets()));
    }
}
