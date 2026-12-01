package com.nexus.api.shared.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mock.env.MockEnvironment;

/** ADR-072 (threat model R2). */
class DataStoreTransportGuardTest {

    private static final String DATABASE = "jdbc:postgresql://db.example.com:5432/nexus";
    private static final String VERIFIED = DATABASE + "?sslmode=verify-full&sslrootcert=/etc/nexus/ca/ca.crt";
    private static final String SECRET = "a-real-database-value";

    private MockEnvironment environment;

    @BeforeEach
    void protectedProduction() {
        environment = new MockEnvironment()
                .withProperty("spring.datasource.url", VERIFIED)
                .withProperty("spring.datasource.password", SECRET)
                .withProperty("spring.flyway.url", VERIFIED)
                .withProperty("spring.flyway.password", SECRET)
                .withProperty("nexus.realtime.fanout", "redis")
                .withProperty("spring.data.redis.ssl.enabled", "true")
                .withProperty("spring.data.redis.password", "a-real-redis-value");
        environment.setActiveProfiles("kubernetes");
    }

    @Test
    void protectedStoresStart() {
        assertThat(DataStoreTransportGuard.problems(environment)).isEmpty();
        assertThatCode(() -> DataStoreTransportGuard.check(environment)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "?sslmode=disable", "?sslmode=prefer", "?sslmode=require", "?sslmode=verify-ca",
            "?ssl=true", "?sslmode", "?sslmode=VERIFY-FULL", "?SSLMODE=verify-full", "?applicationName=sslmode=verify-full",
            "?sslmode=verify-full&sslmode=disable", "?sslmode=disable&sslmode=verify-full",
            "?sslmode=verify-full&%73slmode=disable",
            "?sslmode=verify-full&sslfactory=org.postgresql.ssl.NonValidatingFactory",
            "?sslmode=verify-full&sslhostnameverifier=com.example.AcceptAll",
            "?sslmode=verify-full&socketFactory=com.example.Plain", "?sslmode=verify-full&service=other"})
    void anythingLessThanVerifiedTlsIsRefusedForEveryUrl(String parameters) {
        for (String name : new String[] {"spring.datasource.url", "spring.datasource.hikari.jdbc-url", "spring.flyway.url"}) {
            protectedProduction();
            environment.setProperty(name, DATABASE + parameters);
            assertThat(DataStoreTransportGuard.problems(environment)).as(name).isNotEmpty()
                    .allSatisfy(problem -> assertThat(problem).startsWith(name));
        }
    }

    @Test
    void theAuthoritiesOfTheJvmAreAccepted() {
        environment.setProperty("spring.datasource.url",
                DATABASE + "?sslfactory=org.postgresql.ssl.DefaultJavaSSLFactory&sslmode=verify-full");
        assertThat(DataStoreTransportGuard.problems(environment)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  ", "nexus_local_dev"})
    void anEmptyOrPublicDatabasePasswordIsRefused(String password) {
        environment.setProperty("spring.datasource.password", password);
        assertThat(DataStoreTransportGuard.problems(environment)).hasSize(1);
        environment.setProperty("spring.flyway.password", password);
        assertThat(DataStoreTransportGuard.problems(environment)).hasSize(2);
    }

    @Test
    void aDataSourceThatCannotBeCheckedIsRefused() {
        environment.setProperty("spring.datasource.jndi-name", "jdbc/nexus");
        assertThat(DataStoreTransportGuard.problems(environment)).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"nexus.realtime.fanout", "nexus.cache.invalidation", "nexus.rate-limit.store"})
    void everyUseOfRedisNeedsAPasswordAndTls(String user) {
        environment.setProperty("nexus.realtime.fanout", "local");
        environment.setProperty("spring.data.redis.ssl.enabled", "false");
        environment.setProperty("spring.data.redis.password", "");
        assertThat(DataStoreTransportGuard.problems(environment)).as("Redis is not used").isEmpty();

        environment.setProperty(user, "redis");
        assertThat(DataStoreTransportGuard.problems(environment)).hasSize(2);
        environment.setProperty("spring.data.redis.ssl.enabled", "true");
        assertThat(DataStoreTransportGuard.problems(environment)).hasSize(1);
        environment.setProperty("spring.data.redis.password", "x");
        assertThat(DataStoreTransportGuard.problems(environment)).isEmpty();
    }

    @Test
    void mixedCaseRedisForCacheInvalidationStillRequiresProtection() {
        environment.setProperty("nexus.realtime.fanout", "local");
        environment.setProperty("nexus.cache.invalidation", "REDIS");
        environment.setProperty("spring.data.redis.ssl.enabled", "false");
        environment.setProperty("spring.data.redis.password", "");
        assertThatThrownBy(() -> DataStoreTransportGuard.check(environment))
                .hasMessageContaining("NEXUS_REDIS_TLS").hasMessageContaining("NEXUS_REDIS_PASSWORD");
    }

    @Test
    void aRedisUrlIsRefusedBecauseItOverridesTheCheckedSettings() {
        environment.setProperty("spring.data.redis.url", "redis://cache.example.com");
        assertThat(DataStoreTransportGuard.problems(environment)).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "kubernetes", "prod", "docker", "local", "dev,otel", "dev,prod"})
    void everyProfileIsProtectedExceptPureDevelopmentOnes(String profiles) {
        environment.setProperty("spring.datasource.url", DATABASE + "?password=" + SECRET);
        environment.setActiveProfiles(profiles.isEmpty() ? new String[0] : profiles.split(","));
        assertThatThrownBy(() -> DataStoreTransportGuard.check(environment)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("spring.datasource.url")
                .hasMessageContaining("NEXUS_ALLOW_UNPROTECTED_DATA_STORES")
                .hasMessageNotContaining(SECRET).hasMessageNotContaining("db.example.com");
    }

    @ParameterizedTest
    @ValueSource(strings = {"dev", "test", "dev,test"})
    void developmentProfilesStart(String profiles) {
        environment.setProperty("spring.datasource.url", DATABASE);
        environment.setActiveProfiles(profiles.split(","));
        assertThatCode(() -> DataStoreTransportGuard.check(environment)).doesNotThrowAnyException();
    }

    @Test
    void onlyAnExplicitTrueAllowsUnprotectedStores() {
        environment.setProperty("spring.datasource.url", DATABASE);
        environment.setProperty(DataStoreTransportGuard.ALLOW, "false");
        assertThatThrownBy(() -> DataStoreTransportGuard.check(environment)).isInstanceOf(IllegalStateException.class);
        environment.setProperty(DataStoreTransportGuard.ALLOW, "true");
        assertThatCode(() -> DataStoreTransportGuard.check(environment)).doesNotThrowAnyException();
    }

    /** With the real application.yml: nothing that could connect is created before the refusal. */
    @Test
    void itRefusesBeforeAnyBeanIsCreated() {
        AtomicBoolean created = new AtomicBoolean();
        ApplicationContextRunner application = new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withBean("connectsAtStartup", Object.class, () -> {
                    created.set(true);
                    return new Object();
                })
                .withBean(DataStoreTransportGuard.class);

        application.withPropertyValues("spring.profiles.active=kubernetes").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasMessageContaining("Refusing to start");
        });
        assertThat(created).isFalse();

        application.withPropertyValues("spring.profiles.active=kubernetes", "NEXUS_REALTIME_FANOUT=redis",
                        "spring.datasource.url=" + VERIFIED, "spring.datasource.password=" + SECRET,
                        "NEXUS_REDIS_TLS=true", "NEXUS_REDIS_PASSWORD=x")
                .run(context -> assertThat(context).hasNotFailed());   // Flyway's settings follow the data source's
        assertThat(created).isTrue();
    }
}
