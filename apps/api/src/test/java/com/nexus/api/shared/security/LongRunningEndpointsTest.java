package com.nexus.api.shared.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class LongRunningEndpointsTest {

    private static final String ID = "3f2b8c1e-0d4a-4b6f-9a1e-7c5d2e8f9a01";

    @Test
    void onlyTheAssistantQuestionPost() {
        assertThat(LongRunningEndpoints.isLongRunning("POST", "/projects/" + ID + "/assistant/questions")).isTrue();
        assertThat(LongRunningEndpoints.isLongRunning("GET", "/projects/" + ID + "/assistant/questions")).isFalse();
        assertThat(LongRunningEndpoints.isLongRunning("POST", "/projects/" + ID + "/issues")).isFalse();
        assertThat(LongRunningEndpoints.isLongRunning("POST", "/projects/" + ID + "/assistant/questions/x")).isFalse();
        assertThat(LongRunningEndpoints.isLongRunning("POST", "/projects/not-a-uuid/assistant/questions")).isFalse();
        assertThat(LongRunningEndpoints.isLongRunning("POST", "/x/projects/" + ID + "/assistant/questions")).isFalse();
    }
}
