package com.nexus.api.support.rls;

import com.nexus.api.shared.security.TenantContext;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.DelegatingDataSource;

/**
 * PROTOTYPE (threat model R1), test code only. Tells PostgreSQL the current tenant, for the
 * current transaction, right before a statement is created. Nexus learns the tenant in the
 * MIDDLE of a transaction (access check first, ADR-022), so doing it when the transaction
 * begins would be too early.
 *
 * <p>Transaction-local only: a session setting would go back to the pool. In autocommit nothing
 * is sent, so the policy sees no tenant and returns no rows.
 */
final class TenantSettingDataSource extends DelegatingDataSource {

    private static final Set<String> CREATES_STATEMENT = Set.of("createStatement", "prepareStatement", "prepareCall");
    /** A rollback to a savepoint also undoes a set_config made after it. */
    private static final Set<String> FORGETS = Set.of("commit", "rollback", "setAutoCommit", "close");

    /** How many extra round trips the prototype made. */
    static final AtomicLong ROUND_TRIPS = new AtomicLong();

    TenantSettingDataSource(DataSource target) {
        super(target);
    }

    @Override
    public Connection getConnection() throws SQLException {
        return wrap(super.getConnection());
    }

    @Override
    public Connection getConnection(String username, String password) throws SQLException {
        return wrap(super.getConnection(username, password));
    }

    private static Connection wrap(Connection connection) {
        String[] sent = {""};   // what this transaction was told; "" = no tenant
        return (Connection) Proxy.newProxyInstance(TenantSettingDataSource.class.getClassLoader(),
                new Class<?>[] {Connection.class}, (proxy, method, args) -> {
                    if (CREATES_STATEMENT.contains(method.getName()) && !connection.getAutoCommit()) {
                        String tenant = TenantContext.current().map(UUID::toString).orElse("");
                        if (!tenant.equals(sent[0])) {
                            send(connection, tenant);
                            sent[0] = tenant;
                        }
                    }
                    try {
                        return invoke(connection, method, args);
                    } finally {
                        if (FORGETS.contains(method.getName())) {
                            sent[0] = "";
                        }
                    }
                });
    }

    private static void send(Connection connection, String tenant) throws SQLException {
        try (PreparedStatement set = connection.prepareStatement("SELECT set_config('nexus.tenant', ?, true)")) {
            set.setString(1, tenant);
            set.execute();
        }
        ROUND_TRIPS.incrementAndGet();
    }

    private static Object invoke(Connection connection, Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(connection, args);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        }
    }
}
