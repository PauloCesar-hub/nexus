package com.nexus.api.shared.infrastructure.persistence;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Collection;
import java.util.UUID;

/** Binds many ids as ONE {@code uuid[]} parameter, so the SQL text never depends on how many there are. */
public final class UuidArrays {

    private UuidArrays() {
    }

    public static void bind(PreparedStatement statement, int index, Collection<UUID> ids) throws SQLException {
        statement.setArray(index, statement.getConnection().createArrayOf("uuid", ids.toArray()));
    }
}
