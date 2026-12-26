package com.p2picks.app.delivery;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.Properties;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.postgresql.PGConnection;
import org.postgresql.PGNotification;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.context.ApplicationEventPublisher;

class RealtimeListenerTest {
    private static final String URL = "jdbc:realtime-listener-test:";

    @Test
    void anUnexpectedErrorReconnectsInsteadOfEndingLiveUpdates() throws Exception {
        PGNotification notification = mock(PGNotification.class);
        when(notification.getParameter()).thenReturn("{\"type\":\"test\"}");
        PGConnection postgres = mock(PGConnection.class);
        when(postgres.getNotifications(anyInt())).thenThrow(new IllegalStateException("unexpected"))
                .thenReturn(new PGNotification[] {notification}).thenAnswer(call -> {
                    Thread.sleep(20);
                    return null;
                });
        Connection connection = mock(Connection.class);
        when(connection.createStatement()).thenReturn(mock(Statement.class));
        when(connection.unwrap(PGConnection.class)).thenReturn(postgres);
        Driver driver = mock(Driver.class);
        when(driver.connect(eq(URL), any(Properties.class))).thenReturn(connection);
        DataSourceProperties database = new DataSourceProperties();
        database.setUrl(URL);
        database.setUsername("test");
        database.setPassword("test");
        RealtimeConsumer consumer = mock(RealtimeConsumer.class);
        RealtimeSessions sessions = mock(RealtimeSessions.class);
        RealtimeListener listener = new RealtimeListener(database, mock(DataSource.class), new ObjectMapper(),
                consumer, sessions, mock(ApplicationEventPublisher.class));

        DriverManager.registerDriver(driver);
        try {
            listener.start();
            verify(consumer, timeout(5_000)).onEvent(any());
            // Clients refetch what they may have missed.
            verify(sessions).closeAll();
        } finally {
            listener.stop();
            DriverManager.deregisterDriver(driver);
        }
    }
}
