package com.nexus.api.ai.domain.model;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * A tool call's arguments, validated like a request body (ADR-050): they are model output,
 * and the model can be steered by any text in its context (prompt injection). Unknown
 * names, wrong types, out-of-range numbers and oversized strings are all refused.
 */
public final class ToolArguments {

    private final Map<String, Object> raw;

    public ToolArguments(AssistantTool tool, Map<String, Object> raw) {
        Map<String, Object> arguments = raw == null ? Map.of() : raw;
        for (String name : arguments.keySet()) {
            if (!tool.argumentNames().contains(name)) {
                throw new InvalidToolArgumentsException("unknown argument");
            }
        }
        this.raw = arguments;
    }

    public int intOr(String name, int min, int max, int fallback) {
        Object value = raw.get(name);
        if (value == null) {
            return fallback;
        }
        long n;
        if (value instanceof Integer || value instanceof Long || value instanceof Short) {
            n = ((Number) value).longValue();
        } else if (value instanceof String s && s.strip().matches("\\d{1,9}")) {
            n = Long.parseLong(s.strip());          // small models often quote numbers
        } else {
            throw new InvalidToolArgumentsException(name + " must be an integer");
        }
        if (n < min || n > max) {
            throw new InvalidToolArgumentsException(name + " must be between " + min + " and " + max);
        }
        return (int) n;
    }

    public boolean booleanOr(String name, boolean fallback) {
        Object value = raw.get(name);
        if (value == null) {
            return fallback;
        }
        if (value instanceof Boolean b) {
            return b;
        }
        if ("true".equals(value) || "false".equals(value)) {
            return Boolean.parseBoolean((String) value);
        }
        throw new InvalidToolArgumentsException(name + " must be a boolean");
    }

    /** Stripped; null when absent or blank. */
    public String stringOrNull(String name, int maxLength) {
        Object value = raw.get(name);
        if (value == null) {
            return null;
        }
        if (!(value instanceof String s)) {
            throw new InvalidToolArgumentsException(name + " must be a string");
        }
        String stripped = s.strip();
        if (stripped.length() > maxLength) {
            throw new InvalidToolArgumentsException(name + " is too long");
        }
        return stripped.isEmpty() ? null : stripped;
    }

    /**
     * A set of names from {@code allowed} (upper-cased with {@link Locale#ROOT}). A single
     * string is accepted as a one-element list. Empty when absent.
     */
    public Set<String> namesFrom(String name, Collection<String> allowed, int maxItems) {
        Object value = raw.get(name);
        if (value == null) {
            return Set.of();
        }
        Collection<?> items = value instanceof Collection<?> c ? c : value instanceof String ? java.util.List.of(value)
                : null;
        if (items == null || items.size() > maxItems) {
            throw new InvalidToolArgumentsException(name + " must be a list of at most " + maxItems + " values");
        }
        Set<String> names = new LinkedHashSet<>();
        for (Object item : items) {
            if (!(item instanceof String s) || !allowed.contains(s.strip().toUpperCase(Locale.ROOT))) {
                throw new InvalidToolArgumentsException(name + " must be any of " + String.join(", ", allowed));
            }
            names.add(s.strip().toUpperCase(Locale.ROOT));
        }
        return names;
    }
}
