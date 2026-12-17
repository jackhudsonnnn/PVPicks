package com.p2picks.app.settlement;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.p2picks.app.common.JsonBodies;
import static com.p2picks.app.common.ApiErrors.error;

import com.p2picks.app.common.RetryKey;
import com.p2picks.app.common.ApiErrors;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class SettlementGroupController {
    /**
     * {@code actionByNet} is which settle a selection takes from its net, seen from the viewer (down, up or even):
     * the app adds up the chosen receipts and reads the action here.
     */
    private record GroupView(UUID otherUserId, long netCents, List<SettlementReceiptService.Line> lines,
                             @JsonInclude(JsonInclude.Include.ALWAYS) UUID pendingReviewRevision,
                             List<SettleService.SettleView> pendingSettles,
                             @JsonInclude(JsonInclude.Include.ALWAYS) SettleService.SettleView latestNote,
                             SettleRules.Actions actionByNet) {}
    private record ReviewView(@JsonInclude(JsonInclude.Include.ALWAYS) UUID pendingReviewRevision) {}
    private record SettlePage(List<SettleService.SettleView> items,
                              @JsonInclude(JsonInclude.Include.ALWAYS) String nextCursor) {}

    private final SettlementGroupService groups;
    private final SettlementReviewService reviews;
    private final SettleService settles;

    SettlementGroupController(SettlementGroupService groups, SettlementReviewService reviews, SettleService settles) {
        this.groups = groups;
        this.reviews = reviews;
        this.settles = settles;
    }

    @GetMapping("/people/settle-groups")
    ResponseEntity<?> list(@AuthenticationPrincipal Jwt jwt) {
        var result = groups.read(jwt);
        List<GroupView> views = new ArrayList<>();
        for (var group : result.groups()) {
            long net;
            try {
                net = group.netCents().longValueExact();
            } catch (ArithmeticException exception) {
                return error(409, "group_net_out_of_range", "A receipt group total exceeds the supported range.");
            }
            views.add(new GroupView(group.otherUserId(), net, group.lines(), group.pendingReviewRevision(),
                    group.pendingSettles(), group.latestNote(), SettleRules.ACTIONS));
        }
        return ResponseEntity.ok().body(List.copyOf(views));
    }

    /** Settle chosen open receipts with one person: {"kind": "sent"|"received", "lineIds": [...]}. */
    @PostMapping("/people/{userId}/settles")
    ResponseEntity<?> settle(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID userId,
            @RetryKey String key, @RequestBody JsonNode input) {
        var body = JsonBodies.read(input, SettleBody.class);
        SettleRules.Kind kind = SettleRules.Kind.of(body.kind());
        List<UUID> lineIds = new ArrayList<>();
        if (kind == null || body.lineIds().isEmpty() || body.lineIds().size() > SettleRules.MAX_LINES) {
            return error(400, "bad_request", "A settle kind and 1 to 500 receipt IDs are required.");
        }
        for (String id : body.lineIds()) {
            UUID parsed = JsonBodies.uuid(id);
            if (lineIds.contains(parsed)) throw new JsonBodies.Unreadable();
            lineIds.add(parsed);
        }
        var result = settles.create(jwt, userId, kind, lineIds, SettleForms.note(body.note()), key);
        return ResponseEntity.status(201).body(result.settle());
    }

    /** The receiver rejects a sent settle within its window; its receipts reopen. */
    @PostMapping("/settles/{settleId}/reject")
    ResponseEntity<?> reject(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID settleId,
            @RetryKey String key, @RequestBody(required = false) JsonNode input) {
        String note = input == null ? null : SettleForms.note(JsonBodies.read(input, RejectBody.class).note());
        var result = settles.reject(jwt, settleId, note, key);
        return ResponseEntity.ok().body(result.settle());
    }

    /** The receiver accepts a sent settle within its window, making it final at once. */
    @PostMapping("/settles/{settleId}/accept")
    ResponseEntity<?> accept(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID settleId, @RetryKey String key) {
        var result = settles.accept(jwt, settleId, key);
        return ResponseEntity.ok().body(result.settle());
    }

    /** Every settle with one person, newest first, a page at a time. */
    @GetMapping("/people/{userId}/settles")
    ResponseEntity<?> history(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID userId,
            @RequestParam MultiValueMap<String, String> parameters) {
        if (parameters.keySet().stream().anyMatch(key -> !key.equals("cursor"))
                || parameters.values().stream().anyMatch(values -> values.size() != 1)) {
            return error(400, "bad_request", "Only a cursor is accepted.");
        }
        SettleService.Page page;
        try {
            page = settles.history(jwt, userId, parameters.getFirst("cursor"));
        } catch (IllegalArgumentException | java.time.format.DateTimeParseException exception) {
            return ApiErrors.badCursor();
        }
        if (!page.accessible()) return error(404, "not_found", "No receipts with this person.");
        return ResponseEntity.ok()
                .body(new SettlePage(page.items(), page.nextCursor()));
    }

    @GetMapping("/users/{userId}/settlement-review")
    ResponseEntity<?> review(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID userId) {
        var result = reviews.read(jwt, userId);
        if (!result.accessible()) return error(404, "not_found", "Settlement review not found.");
        return ResponseEntity.ok().body(new ReviewView(result.pendingReviewRevision()));
    }

    @PostMapping("/users/{userId}/settlement-review/acknowledge")
    ResponseEntity<?> acknowledge(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID userId,
            @RetryKey String key, @RequestBody JsonNode input) {
        UUID revision = JsonBodies.uuid(JsonBodies.read(input, AcknowledgeBody.class).revision());
        reviews.acknowledge(jwt, userId, revision, key);
        return ResponseEntity.noContent().build();
    }


    record SettleBody(@JsonProperty(required = true) String kind, @JsonProperty(required = true) List<String> lineIds,
            String note) {}

    /** Optional: why the receiver doesn't agree, for the sender to see. */
    record RejectBody(String note) {}

    record AcknowledgeBody(@JsonProperty(required = true) String revision) {}
}
