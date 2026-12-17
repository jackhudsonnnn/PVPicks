package com.p2picks.app;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.DelegatingDataSource;

/**
 * The SQL the current thread sends while {@link #record} runs, for tests that count a request's queries
 * ({@code ReadCostIntegrationTest}). Integration tests wrap the app's DataSource in it; outside {@code record} it only
 * passes calls through. MockMvc serves a request on the test's own thread, so a recording holds exactly that request's
 * statements and none from background jobs.
 */
public final class StatementLog extends DelegatingDataSource {
    private static final ThreadLocal<List<String>> recording = new ThreadLocal<>();
    private static final Set<String> STATEMENT_EXECUTES = Set.of("execute", "executeQuery", "executeUpdate",
            "executeLargeUpdate", "addBatch");

    /** Something to run while recording. */
    public interface Action {
        void run() throws Exception;
    }

    public StatementLog(DataSource target) {
        super(target);
    }

    /** Runs the action and returns the SQL this thread prepared or executed meanwhile, in order. */
    public static List<String> record(Action action) throws Exception {
        List<String> statements = new ArrayList<>();
        recording.set(statements);
        try {
            action.run();
        } finally {
            recording.remove();
        }
        return statements;
    }

    private static void log(Object sql) {
        List<String> statements = recording.get();
        if (statements != null && sql instanceof String text) statements.add(text);
    }

    @Override
    public Connection getConnection() throws SQLException {
        return connection(super.getConnection());
    }

    @Override
    public Connection getConnection(String username, String password) throws SQLException {
        return connection(super.getConnection(username, password));
    }

    private static Connection connection(Connection target) {
        return proxy(Connection.class, (proxy, method, args) -> {
            String name = method.getName();
            // Prepared and callable statements pass through unwrapped: their SQL is logged as they're prepared.
            if (name.equals("prepareStatement") || name.equals("prepareCall")) log(args[0]);
            Object result = invoke(method, target, args);
            if (name.equals("createStatement")) return statement((Statement) result);
            return result;
        });
    }

    private static Statement statement(Statement target) {
        return proxy(Statement.class, (proxy, method, args) -> {
            if (STATEMENT_EXECUTES.contains(method.getName()) && args != null && args.length > 0) log(args[0]);
            return invoke(method, target, args);
        });
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return (T) Proxy.newProxyInstance(StatementLog.class.getClassLoader(), new Class<?>[] {type}, handler);
    }

    private static Object invoke(java.lang.reflect.Method method, Object target, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException exception) {
            throw exception.getCause();
        }
    }
}
