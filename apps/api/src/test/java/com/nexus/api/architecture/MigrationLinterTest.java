package com.nexus.api.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The linter itself (ADR-060): every rule fires on its bad case and stays quiet on the safe pattern. */
class MigrationLinterTest {

    private static List<String> rules(String sql) {
        return MigrationLinter.lint("V99__t.sql", sql).stream().map(MigrationLinter.Violation::rule).toList();
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
        "index-not-concurrent         | CREATE INDEX ix_a ON issues (title);",
        "index-not-concurrent         | create unique index ix_b on public.issues (x);",
        "drop                         | ALTER TABLE issues DROP COLUMN legacy;",
        "drop                         | alter table issues drop legacy;",
        "drop                         | DROP TABLE old_things;",
        "rename                       | ALTER TABLE issues RENAME COLUMN a TO b;",
        "rename                       | ALTER TABLE issues RENAME TO tickets;",
        "column-type                  | ALTER TABLE issues ALTER COLUMN title TYPE text;",
        "column-type                  | ALTER TABLE issues ALTER COLUMN n SET DATA TYPE bigint;",
        "set-not-null                 | ALTER TABLE issues ALTER COLUMN title SET NOT NULL;",
        "add-not-null-without-default | ALTER TABLE issues ADD COLUMN weight INT NOT NULL;",
        "constraint-not-valid         | ALTER TABLE issues ADD CONSTRAINT fk_x FOREIGN KEY (p) REFERENCES projects (id);",
        "constraint-not-valid         | ALTER TABLE issues ADD CONSTRAINT ck_x CHECK (n > 0);",
        "lock-table                   | LOCK TABLE issues IN ACCESS EXCLUSIVE MODE;",
    })
    void eachRuleFiresOnItsBadCase(String rule, String sql) {
        assertThat(rules(sql)).containsExactly(rule);
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
        "concurrent index                 | CREATE INDEX CONCURRENTLY ix_a ON issues (title);",
        "nullable column                  | ALTER TABLE issues ADD COLUMN weight INT;",
        "not null with default            | ALTER TABLE issues ADD COLUMN weight INT NOT NULL DEFAULT 0;",
        "constraint not valid             | ALTER TABLE issues ADD CONSTRAINT ck_x CHECK (n > 0) NOT VALID;",
        "validate later                   | ALTER TABLE issues VALIDATE CONSTRAINT ck_x;",
        "drop default                     | ALTER TABLE issues ALTER COLUMN w DROP DEFAULT;",
        "drop not null (expand)           | ALTER TABLE issues ALTER COLUMN w DROP NOT NULL;",
        "drop constraint                  | ALTER TABLE issues DROP CONSTRAINT ck_x;",
        "words in a comment               | -- DROP TABLE issues; ALTER TABLE x RENAME TO y\\nSELECT 1;",
        "words in a string                | INSERT INTO notes VALUES ('DROP TABLE issues; LOCK TABLE x');",
        "words in a function body         | CREATE FUNCTION f() RETURNS int AS $$ BEGIN DROP TABLE t; END $$ LANGUAGE plpgsql;",
    })
    void safePatternsPass(String name, String sql) {
        assertThat(rules(sql.replace("\\n", "\n"))).isEmpty();
    }

    @Test
    void aTableCreatedInTheSameFileIsExempt() {
        assertThat(rules("""
                CREATE TABLE things (id UUID PRIMARY KEY, n INT);
                CREATE INDEX ix_things_n ON things (n);
                ALTER TABLE things ADD CONSTRAINT ck_n CHECK (n > 0);
                ALTER TABLE things ALTER COLUMN n SET NOT NULL;
                """)).isEmpty();
    }

    @Test
    void aConcurrentIndexMustBeAlone() {
        assertThat(rules("""
                ALTER TABLE issues ADD COLUMN w INT;
                CREATE INDEX CONCURRENTLY ix_w ON issues (w);
                """)).containsExactly("concurrent-index-alone");
    }

    @Test
    void aReasonedMarkerAllowsItsRuleOnly() {
        String sql = """
                -- migration-safety: allow drop -- contract step: unused since 1.4, see ADR-099
                ALTER TABLE issues DROP COLUMN legacy;
                ALTER TABLE issues RENAME COLUMN a TO b;
                """;
        assertThat(rules(sql)).containsExactly("rename");
    }

    @Test
    void markersMustBeRealUsedAndKnown() {
        assertThat(rules("-- migration-safety: allow drop -- ok\nALTER TABLE issues DROP COLUMN x;"))
                .as("reason too short").contains("drop");
        assertThat(rules("-- migration-safety: allow dorp -- a typo in the rule name here\nSELECT 1;"))
                .containsExactly("dorp");
        assertThat(rules("-- migration-safety: allow drop -- nothing is dropped in this file at all\nSELECT 1;"))
                .as("stale marker").containsExactly("drop");
    }
}
