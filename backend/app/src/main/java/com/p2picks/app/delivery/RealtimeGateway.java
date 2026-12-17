package com.p2picks.app.delivery;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.user.SimpSession;
import org.springframework.messaging.simp.user.SimpSubscription;
import org.springframework.messaging.simp.user.SimpUser;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import org.springframework.stereotype.Component;

/**
 * Sends invalidations to this instance's subscribers. There are no shared broadcast topics: every message
 * goes to one WebSocket session after rechecking that its login is valid and, for table feeds, that its user
 * is still a current member. A missed revocation therefore cannot keep leaking updates.
 */
@Component
class RealtimeGateway {
    static final String TABLE_DESTINATION = "/queue/tables/%s%s";
    static final String SETTLEMENTS_DESTINATION = "/queue/settlements";
    static final String PERSONAL_DESTINATION = "/queue/me";
    /** Sports scores only, the same for every signed-in player. */
    static final String TICKER_DESTINATION = "/queue/ticker";

    /** A table's feeds: its bets, its chat, and the table view itself (settings, hosts, members). */
    enum TableFeed {
        BETS("/bets"), CHAT("/chat"), VIEW("");

        final String suffix;

        TableFeed(String suffix) {
            this.suffix = suffix;
        }
    }

    private final SimpMessagingTemplate messaging;
    private final SimpUserRegistry users;
    private final RealtimeSessions sessions;
    private final RealtimeAccess access;

    RealtimeGateway(SimpMessagingTemplate messaging, SimpUserRegistry users, RealtimeSessions sessions,
            RealtimeAccess access) {
        this.messaging = messaging;
        this.users = users;
        this.sessions = sessions;
        this.access = access;
    }

    /**
     * Sends to current members subscribed to the table feed; when {@code onlyUsers} is not null, only to those
     * of them in that set. Bet and chat changes also go to each member's personal feed, which Home listens on
     * instead of subscribing to every table (docs/site/adr/0006-realtime-fan-out.md).
     *
     * <p>Sockets are found from the table's members (one indexed query, at most 500 rows) through the user
     * registry, never by scanning every subscription on the instance.
     */
    void toTable(UUID tableId, TableFeed feed, Invalidation invalidation, Set<UUID> onlyUsers) {
        if (users.getUserCount() == 0) return;
        String tableFeed = "/user" + TABLE_DESTINATION.formatted(tableId, feed.suffix);
        String personalFeed = "/user" + PERSONAL_DESTINATION;
        boolean home = feed != TableFeed.VIEW && onlyUsers == null;
        Map<String, String> table = new HashMap<>();
        Map<String, String> personal = new HashMap<>();
        for (UUID member : access.tableMembers(tableId)) {
            if (onlyUsers != null && !onlyUsers.contains(member)) continue;
            SimpUser user = users.getUser(member.toString());
            if (user == null) continue;
            for (SimpSession session : user.getSessions()) {
                for (SimpSubscription subscription : session.getSubscriptions()) {
                    if (subscription.getDestination().equals(tableFeed)) table.put(session.getId(), user.getName());
                    else if (home && subscription.getDestination().equals(personalFeed)) {
                        personal.put(session.getId(), user.getName());
                    }
                }
            }
        }
        Set<String> sockets = new HashSet<>(table.keySet());
        sockets.addAll(personal.keySet());
        if (sockets.isEmpty()) return;
        Set<String> valid = sessions.valid(sockets);
        send(TABLE_DESTINATION.formatted(tableId, feed.suffix), invalidation, table, valid);
        send(PERSONAL_DESTINATION, invalidation, personal, valid);
    }

    /** Sends to the user's own subscriptions of a personal destination. */
    void toUser(UUID userId, String destination, Invalidation invalidation) {
        SimpUser user = users.getUser(userId.toString());
        if (user == null) return;
        String subscribed = "/user" + destination;
        Map<String, String> subscribers = new HashMap<>();
        for (SimpSession session : user.getSessions()) {
            for (SimpSubscription subscription : session.getSubscriptions()) {
                if (subscription.getDestination().equals(subscribed)) subscribers.put(session.getId(), user.getName());
            }
        }
        if (subscribers.isEmpty()) return;
        send(destination, invalidation, subscribers, sessions.valid(subscribers.keySet()));
    }

    /** Sends to every subscriber of a destination whose login is still valid. */
    void toSubscribers(String destination, Invalidation invalidation) {
        String subscribed = "/user" + destination;
        Map<String, String> subscribers = new HashMap<>();
        for (SimpSubscription subscription : users.findSubscriptions(s -> s.getDestination().equals(subscribed))) {
            subscribers.put(subscription.getSession().getId(), subscription.getSession().getUser().getName());
        }
        if (subscribers.isEmpty()) return;
        send(destination, invalidation, subscribers, sessions.valid(subscribers.keySet()));
    }

    private void send(String destination, Invalidation invalidation, Map<String, String> subscribers,
            Set<String> valid) {
        subscribers.forEach((socketId, user) -> {
            if (!valid.contains(socketId)) return;
            SimpMessageHeaderAccessor headers = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
            headers.setSessionId(socketId);
            headers.setLeaveMutable(true);
            messaging.convertAndSendToUser(user, destination, invalidation, headers.getMessageHeaders());
        });
    }
}
