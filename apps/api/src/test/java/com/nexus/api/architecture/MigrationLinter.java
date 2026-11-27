package com.nexus.api.architecture;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Zero-downtime rules for Flyway migrations (ROADMAP 12.6, ADR-060). During a rolling deployment
 * the OLD application runs against the NEW schema, and a migration that takes a long exclusive
 * lock stops every request on that table. Each rule below names an operation that breaks one of
 * those; it is allowed only with an explicit, reasoned marker in the same file:
 *
 * <pre>-- migration-safety: allow drop -- contract step: column unused since release 1.4 (ADR-0xx)</pre>
 *
 * A marker for an unknown rule, or one that allows nothing, is itself a violation. Statements on a
 * table CREATED in the same file are exempt: nobody else uses it yet.
 */
final class MigrationLinter {

    static final Map<String, String> RULES = new LinkedHashMap<>();

    static {
        RULES.put("index-not-concurrent", "CREATE INDEX on an existing table blocks writes for the whole build: "
                + "use CREATE INDEX CONCURRENTLY in a migration of its own");
        RULES.put("concurrent-index-alone", "CREATE INDEX CONCURRENTLY cannot run in a transaction: put it in a "
                + "migration with nothing else");
        RULES.put("drop", "DROP TABLE/COLUMN is a CONTRACT step: the previous release may still use it");
        RULES.put("rename", "RENAME breaks the previous release, which still uses the old name: add, copy, then drop");
        RULES.put("column-type", "ALTER COLUMN ... TYPE rewrites the table under an exclusive lock");
        RULES.put("set-not-null", "SET NOT NULL scans the table under an exclusive lock: add a CHECK (... IS NOT "
                + "NULL) NOT VALID, VALIDATE it, then SET NOT NULL");
        RULES.put("add-not-null-without-default", "ADD COLUMN ... NOT NULL without DEFAULT fails on a non-empty "
                + "table and breaks inserts from the previous release");
        RULES.put("constraint-not-valid", "ADD FOREIGN KEY/CHECK validates every row under a lock: add it NOT "
                + "VALID, then VALIDATE CONSTRAINT in a later statement");
        RULES.put("lock-table", "LOCK TABLE stops traffic on that table");
    }

    record Violation(String file, String rule, String statement) {
        @Override
        public String toString() {
            return file + " [" + rule + "] " + RULES.getOrDefault(rule, "unknown rule") + "\n    > " + statement;
        }
    }

    private static final Pattern MARKER =
            Pattern.compile("--\\s*migration-safety:\\s*allow\\s+([a-z-]+)\\s*--\\s*(.+)");
    private static final Pattern CREATE_TABLE =
            Pattern.compile("create\\s+table\\s+(?:if\\s+not\\s+exists\\s+)?([a-z_][a-z0-9_.]*)");
    private static final Pattern CREATE_INDEX = Pattern.compile(
            "^create\\s+(?:unique\\s+)?index\\s+(concurrently\\s+)?(?:if\\s+not\\s+exists\\s+)?[a-z0-9_]*\\s*on\\s+"
                    + "(?:only\\s+)?([a-z_][a-z0-9_.]*)");
    private static final Pattern ALTER_TABLE =
            Pattern.compile("^alter\\s+table\\s+(?:if\\s+exists\\s+)?(?:only\\s+)?([a-z_][a-z0-9_.]*)\\s+(.*)$");

    private MigrationLinter() {
    }

    static List<Violation> lint(String file, String sql) {
        Map<String, String> allowed = new LinkedHashMap<>();
        List<Violation> violations = new ArrayList<>();
        for (String line : sql.split("\n")) {
            Matcher m = MARKER.matcher(line.trim().toLowerCase(Locale.ROOT));
            if (m.find()) {
                String rule = m.group(1);
                if (!RULES.containsKey(rule)) {
                    violations.add(new Violation(file, rule, "marker for an unknown rule"));
                } else if (m.group(2).trim().length() < 15) {
                    violations.add(new Violation(file, rule, "marker needs a real reason (15+ characters)"));
                } else {
                    allowed.put(rule, m.group(2).trim());
                }
            }
        }

        List<String> statements = statements(sql);
        Set<String> createdHere = new HashSet<>();
        for (String s : statements) {
            Matcher m = CREATE_TABLE.matcher(s);
            if (m.find()) {
                createdHere.add(bare(m.group(1)));
            }
        }

        Set<String> used = new HashSet<>();
        boolean concurrent = statements.stream().anyMatch(s -> s.matches("^create\\s+(unique\\s+)?index\\s+concurrently.*"));
        if (concurrent && statements.size() > 1) {
            report(file, "concurrent-index-alone", statements.getFirst(), allowed, used, violations);
        }
        for (String s : statements) {
            Matcher index = CREATE_INDEX.matcher(s);
            if (index.find() && index.group(1) == null && !createdHere.contains(bare(index.group(2)))) {
                report(file, "index-not-concurrent", s, allowed, used, violations);
            }
            if (s.matches("^drop\\s+table.*")) {
                report(file, "drop", s, allowed, used, violations);
            }
            if (s.matches("^lock\\s+(table\\s+)?.*")) {
                report(file, "lock-table", s, allowed, used, violations);
            }
            Matcher alter = ALTER_TABLE.matcher(s);
            if (!alter.find() || createdHere.contains(bare(alter.group(1)))) {
                continue;
            }
            String action = alter.group(2);
            if (action.matches(".*\\bdrop\\s+(column\\s+)?(?!constraint\\b|default\\b|not\\s+null\\b)[a-z_].*")
                    && !action.matches(".*\\balter\\s+column\\s+[a-z0-9_]+\\s+drop\\s+(default|not\\s+null).*")) {
                report(file, "drop", s, allowed, used, violations);
            }
            if (action.matches("^rename\\b.*")) {
                report(file, "rename", s, allowed, used, violations);
            }
            if (action.matches(".*\\balter\\s+(column\\s+)?[a-z0-9_]+\\s+(set\\s+data\\s+)?type\\b.*")) {
                report(file, "column-type", s, allowed, used, violations);
            }
            if (action.matches(".*\\bset\\s+not\\s+null\\b.*")) {
                report(file, "set-not-null", s, allowed, used, violations);
            }
            if (action.matches(".*\\badd\\s+(column\\s+)?.*\\bnot\\s+null\\b.*") && !action.matches(".*\\bdefault\\b.*")
                    && !action.matches(".*\\badd\\s+constraint\\b.*")) {
                report(file, "add-not-null-without-default", s, allowed, used, violations);
            }
            if (action.matches(".*\\badd\\s+(constraint\\s+[a-z0-9_]+\\s+)?(foreign\\s+key|check)\\b.*")
                    && !action.matches(".*\\bnot\\s+valid\\b.*")) {
                report(file, "constraint-not-valid", s, allowed, used, violations);
            }
        }
        for (String rule : allowed.keySet()) {
            if (!used.contains(rule)) {
                violations.add(new Violation(file, rule, "marker allows nothing in this file - remove it"));
            }
        }
        return violations;
    }

    private static void report(String file, String rule, String statement, Map<String, String> allowed,
                               Set<String> used, List<Violation> violations) {
        if (allowed.containsKey(rule)) {
            used.add(rule);
        } else {
            violations.add(new Violation(file, rule, statement));
        }
    }

    /** Lower-cased statements, without comments and dollar-quoted bodies, whitespace collapsed. */
    static List<String> statements(String sql) {
        String s = sql.toLowerCase(Locale.ROOT)
                .replaceAll("(?s)\\$([a-z_]*)\\$.*?\\$\\1\\$", "''")   // function bodies
                .replaceAll("(?s)/\\*.*?\\*/", " ")
                .replaceAll("--[^\n]*", " ")
                .replaceAll("'(?:[^']|'')*'", "''");                      // string literals
        List<String> out = new ArrayList<>();
        for (String part : s.split(";")) {
            String t = part.replaceAll("\\s+", " ").trim();
            if (!t.isEmpty()) {
                out.add(t);
            }
        }
        return out;
    }

    private static String bare(String table) {
        int dot = table.lastIndexOf('.');
        return dot < 0 ? table : table.substring(dot + 1);
    }
}
