package com.nexus.api.shared.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class RuntimeRolesTest {

    @Test
    void parsesRolesCaseAndSpaceInsensitively() {
        RuntimeRoles both = new RuntimeRoles(" API , Worker ");
        assertThat(both.api()).isTrue();
        assertThat(both.worker()).isTrue();
        assertThat(new RuntimeRoles("worker").api()).isFalse();
        assertThat(new RuntimeRoles("api").worker()).isFalse();
    }

    @Test
    void unknownOrEmptyRolesRefuseToStart() {
        assertThatThrownBy(() -> new RuntimeRoles("api,scheduler")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new RuntimeRoles(" , ")).isInstanceOf(IllegalStateException.class);
    }
}
