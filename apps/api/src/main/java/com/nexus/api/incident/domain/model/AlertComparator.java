package com.nexus.api.incident.domain.model;

import java.math.BigDecimal;

/** How a sample is compared with a rule's threshold. Exact decimal arithmetic: no 0.1 + 0.2 surprises. */
public enum AlertComparator {
    GT,
    GTE,
    LT,
    LTE;

    public boolean breaches(BigDecimal value, BigDecimal threshold) {
        int c = value.compareTo(threshold);
        return switch (this) {
            case GT -> c > 0;
            case GTE -> c >= 0;
            case LT -> c < 0;
            case LTE -> c <= 0;
        };
    }
}
