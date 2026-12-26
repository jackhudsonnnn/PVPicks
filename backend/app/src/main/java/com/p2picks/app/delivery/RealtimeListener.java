package com.p2picks.app.delivery;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.p2picks.app.common.CommittedEvent;
import com.p2picks.app.common.Outbox;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Properties;
import javax.sql.DataSource;
import org.postgresql.PGConnection;
import org.postgresql.PGNotification;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Listens for {@link Outbox} events on its own PostgreSQL connection (outside the pool) and hands each one, in commit
 * order, first to in-process listeners ({@link CommittedEvent}) and then to {@link RealtimeConsumer}. Every instance
 * listens, so each serves its own WebSocket sessions.
 *
 * <p>It starts listening before the application reports ready. Events committed while the connection is down are
 * lost, so after reconnecting it closes this instance's sockets: clients reconnect and refetch, the same recovery as
 * any dropped socket. An idle connection is checked every {@link #HEARTBEAT_MS} ms, so a silently dead one is noticed.
 */
@Component
class RealtimeListener implements SmartLifecycle {
    private static final Logger log = LoggerFactory.getLogger(RealtimeListener.class);
    private static final int WAIT_MS = 1000;
    private static final long HEARTBEAT_MS = 30_000;
    private static final long MAX_BACKOFF_MS = 10_000;

    private final DataSourceProperties database;
    /** The pool's own driver properties (TLS settings among them), so this connection is made the same way. */
    private final Properties driverProperties = new Properties();
    private final ObjectMapper json;
    private final RealtimeConsumer consumer;
    private final RealtimeSessions sessions;
    private final ApplicationEventPublisher events;
    private volatile boolean running;
    private volatile Connection connection;
    private Thread thread;

    RealtimeListener(DataSourceProperties database, DataSource pool, ObjectMapper json, RealtimeConsumer consumer,
            RealtimeSessions sessions, ApplicationEventPublisher events) {
        this.database = database;
        if (pool instanceof HikariDataSource hikari) driverProperties.putAll(hikari.getDataSourceProperties());
        this.json = json;
        this.consumer = consumer;
        this.sessions = sessions;
        this.events = events;
    }

    @Override
    public void start() {
        running = true;
        try {
            connection = listen();
        } catch (SQLException exception) {
            log.warn("Realtime listener could not connect; retrying: {}", exception.getMessage());
        }
        thread = Thread.ofPlatform().name("realtime-listener").daemon().start(this::run);
    }

    @Override
    public void stop() {
        running = false;
        close(connection);
        try {
            thread.join(5_000);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    private void run() {
        long backoff = 500;
        long lastCheck = System.currentTimeMillis();
        while (running) {
            try {
                if (connection == null) {
                    connection = listen();
                    log.info("Realtime listener reconnected; closing this server's sockets so clients refetch");
                    sessions.closeAll();
                    backoff = 500;
                }
                PGNotification[] batch = connection.unwrap(PGConnection.class).getNotifications(WAIT_MS);
                if (batch != null && batch.length > 0) {
                    for (PGNotification notification : batch) deliver(notification.getParameter());
                } else if (System.currentTimeMillis() - lastCheck > HEARTBEAT_MS) {
                    try (Statement statement = connection.createStatement()) {
                        statement.execute("SELECT 1");
                    }
                    lastCheck = System.currentTimeMillis();
                }
            } catch (SQLException | RuntimeException exception) {
                if (!running) break;
                // Whatever went wrong, start over on a new connection: if this thread ended, live updates would stop
                // for everyone until a restart.
                if (exception instanceof SQLException) {
                    log.warn("Realtime listener lost PostgreSQL; reconnecting: {}", exception.getMessage());
                } else {
                    log.error("Realtime listener failed; reconnecting", exception);
                }
                close(connection);
                connection = null;
                sleep(backoff);
                backoff = Math.min(backoff * 2, MAX_BACKOFF_MS);
            }
        }
        close(connection);
    }

    private void deliver(String body) {
        try {
            JsonNode envelope = json.readTree(body);
            events.publishEvent(new CommittedEvent(envelope));
            consumer.onEvent(envelope);
        } catch (Exception exception) {
            // Delivery is best effort: a bad event must not stop the ones behind it.
            log.warn("Skipped an event", exception);
        }
    }

    private Connection listen() throws SQLException {
        Properties properties = new Properties();
        properties.putAll(driverProperties);
        if (database.determineUsername() != null) properties.setProperty("user", database.determineUsername());
        if (database.determinePassword() != null) properties.setProperty("password", database.determinePassword());
        properties.setProperty("ApplicationName", "p2picks-realtime");
        properties.setProperty("tcpKeepAlive", "true");
        properties.setProperty("socketTimeout", "60");
        Connection opened = DriverManager.getConnection(database.determineUrl(), properties);
        try (Statement statement = opened.createStatement()) {
            statement.execute("LISTEN " + Outbox.CHANNEL);
        } catch (SQLException exception) {
            close(opened);
            throw exception;
        }
        return opened;
    }

    private static void close(Connection connection) {
        if (connection == null) return;
        try {
            connection.close();
        } catch (SQLException ignored) {
            // Already gone.
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }
}
