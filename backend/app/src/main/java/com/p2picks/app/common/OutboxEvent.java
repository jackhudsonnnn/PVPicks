package com.p2picks.app.common;

/**
 * Every event the application publishes ({@link Outbox}), with the aggregate type it is about. Event names are
 * versioned; change a payload by adding a new version, not by editing one.
 */
public enum OutboxEvent {
    USER_PROFILE_CHANGED("user", "user.profile.changed.v1"),

    TABLE_CREATED("table", "table.created.v1"),
    TABLE_PROFILE_CHANGED("table", "table.profile.changed.v1"),
    TABLE_SETTINGS_CHANGED("table", "table.settings.changed.v1"),
    TABLE_HOST_CHANGED("table", "table.host.changed.v1"),
    TABLE_MEMBER_JOINED("table", "table.member.joined.v1"),
    TABLE_MEMBER_REMOVED("table", "table.member.removed.v1"),
    TABLE_MEMBER_PERMISSION_CHANGED("table", "table.member.permission.changed.v1"),
    /** Points moved for the whole table: Settle table, a top-up or new starting points. Payload {@code tableId}. */
    TABLE_POINTS_CHANGED("table", "table.points.changed.v1"),
    /** The host ticked or unticked a standing's Settled box: only that standing's player and host may learn it. */
    TABLE_STANDING_SETTLED("table", "table.standing.settled.v1"),
    TABLE_ARCHIVED("table", "table.archived.v1"),
    /** Keyed by the invited user so it can reach them before they join the table. */
    TABLE_INVITATION_CREATED("user", "table.invitation.created.v1"),

    CHAT_MESSAGE_CREATED("chat", "chat.message.created.v1"),
    CHAT_REACTION_CHANGED("chat", "chat.reaction.changed.v1"),
    CHAT_POLL_VOTED("chat", "chat.poll.voted.v1"),

    BET_CREATED("bet", "bet.created.v1"),
    BET_PICK_COUNT_CHANGED("bet", "bet.pick_count.changed.v1"),
    BET_LOCKED("bet", "bet.locked.v1"),
    BET_RESOLVED("bet", "bet.resolved.v1"),
    /** A card game (Jackblack, Hold'em) moved on: someone joined, chose, bet, dealt or timed out (domain rules). */
    BET_CARD_GAME_CHANGED("bet", "bet.card_game.changed.v1"),

    /** A feed poll changed at least one game snapshot; keyed by league. */
    SPORTS_GAMES_CHANGED("sports_feed", "sports.games.changed.v1"),
    /** One game's snapshot, player lines or plays changed; keyed by game id, payload {@code gameId}. */
    SPORTS_GAME_CHANGED("game", "sports.game.changed.v1");

    private final String aggregateType;
    private final String eventType;

    OutboxEvent(String aggregateType, String eventType) {
        this.aggregateType = aggregateType;
        this.eventType = eventType;
    }

    public String aggregateType() {
        return aggregateType;
    }

    public String eventType() {
        return eventType;
    }
}
