package com.nexus.api.shared.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.jpa.JpaSystemException;
import org.springframework.transaction.CannotCreateTransactionException;

class DatabaseFailuresTest {

    @Test
    void aFullDiskThroughHibernateIsUnavailable() {
        // Chaos F4: "could not extend file ... No space left on device", as Hibernate raises it.
        var hibernate = new JpaSystemException(new RuntimeException("could not execute statement",
                new SQLException("could not extend file", "53100")));
        assertThat(DatabaseFailures.isUnavailable(hibernate)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"08006", "08001", "53100", "53200", "53300", "57P01", "57P02", "57P03", "58030"})
    void transientStatesAreUnavailable(String state) {
        assertThat(DatabaseFailures.isUnavailable(new SQLException("x", state))).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"23505", "23503", "40001", "40P01", "42P01", "22001", "57014", "XX000"})
    void dataAndProgrammingErrorsAreNot(String state) {
        // A constraint violation, a serialization failure or a bug must stay what it is.
        assertThat(DatabaseFailures.isUnavailable(new DataIntegrityViolationException("x",
                new SQLException("x", state)))).isFalse();
    }

    @Test
    void springsTranslatedFailuresAreUnavailable() {
        assertThat(DatabaseFailures.isUnavailable(new DataAccessResourceFailureException("x"))).isTrue();
        assertThat(DatabaseFailures.isUnavailable(new CannotCreateTransactionException("x"))).isTrue();
    }

    @Test
    void noStateAndNoCauseIsNot() {
        assertThat(DatabaseFailures.isUnavailable(new SQLException("x"))).isFalse();
        assertThat(DatabaseFailures.isUnavailable(new IllegalStateException("x"))).isFalse();
        assertThat(DatabaseFailures.isUnavailable(null)).isFalse();
    }

    @Test
    void aCauseCycleTerminates() {
        var a = new RuntimeException("a");
        var b = new RuntimeException("b", a);
        a.initCause(b);
        assertThat(DatabaseFailures.isUnavailable(b)).isFalse();
    }
}
