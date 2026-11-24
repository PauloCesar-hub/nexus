package com.nexus.api.identity.infrastructure.persistence;

import com.nexus.api.identity.domain.model.LoginAttempts;
import com.nexus.api.identity.domain.repository.LoginThrottleRepository;
import java.time.Duration;
import java.util.Map;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class LoginThrottleRepositoryAdapter implements LoginThrottleRepository {

    private static final String RECORD = """
            INSERT INTO login_throttles AS t (email_key, attempts, window_started_at)
            VALUES (:key, 1, now())
            ON CONFLICT (email_key) DO UPDATE SET
                attempts = CASE WHEN t.window_started_at <= now() - make_interval(secs => :windowSeconds)
                                THEN 1 ELSE t.attempts + 1 END,
                window_started_at = CASE WHEN t.window_started_at <= now() - make_interval(secs => :windowSeconds)
                                         THEN now() ELSE t.window_started_at END
            RETURNING attempts, window_started_at
            """;

    private final NamedParameterJdbcTemplate jdbc;

    public LoginThrottleRepositoryAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public LoginAttempts record(String emailKey, Duration window) {
        return jdbc.queryForObject(RECORD, Map.of("key", emailKey, "windowSeconds", window.toSeconds()),
                (rs, row) -> new LoginAttempts(rs.getInt("attempts"), rs.getTimestamp("window_started_at").toInstant()));
    }

    @Override
    public void clear(String emailKey) {
        jdbc.update("DELETE FROM login_throttles WHERE email_key = :key", Map.of("key", emailKey));
    }
}
