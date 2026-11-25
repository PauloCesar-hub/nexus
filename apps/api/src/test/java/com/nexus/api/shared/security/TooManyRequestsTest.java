package com.nexus.api.shared.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class TooManyRequestsTest {

    @Test
    void retryAfterIsWholeSecondsRoundedUpAndNeverZero() {
        assertThat(TooManyRequests.retryAfterSeconds(Duration.ZERO)).isEqualTo("1");
        assertThat(TooManyRequests.retryAfterSeconds(Duration.ofMillis(1))).isEqualTo("1");
        assertThat(TooManyRequests.retryAfterSeconds(Duration.ofMillis(1000))).isEqualTo("1");
        assertThat(TooManyRequests.retryAfterSeconds(Duration.ofMillis(1001))).isEqualTo("2");
        assertThat(TooManyRequests.retryAfterSeconds(Duration.ofSeconds(-3))).isEqualTo("1");
    }
}
