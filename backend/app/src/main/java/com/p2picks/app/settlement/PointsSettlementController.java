package com.p2picks.app.settlement;

import static com.p2picks.app.common.ApiErrors.error;
import static com.p2picks.app.common.ApiErrors.unauthorized;

import com.p2picks.app.common.RetryKey;
import com.p2picks.app.common.ApiErrors;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class PointsSettlementController {
    private final TablePointsSettlementService settlements;

    PointsSettlementController(TablePointsSettlementService settlements) {
        this.settlements = settlements;
    }

    @PostMapping("/tables/{tableId}/settle-points")
    ResponseEntity<?> settle(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tableId,
            @RetryKey String key) {
        var result = settlements.settle(jwt, tableId, key);
        var view = settlements.readForHost(jwt, result.settlementId());
        if (!view.authenticated()) return unauthorized();
        if (view.settlement() == null) return notFound();
        return ResponseEntity.status(201).body(view.settlement());
    }

    private static ResponseEntity<Map<String, String>> notFound() {
        return error(404, "not_found", "Table or settlement not found.");
    }
}
