package com.nexus.api.shared.infrastructure.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nexus.api.support.TestCertificate;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.ssl.SslAutoConfiguration;
import org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;

/**
 * ADR-072: the Redis settings of the real {@code application.yml} against real servers with TLS, a
 * password and a private authority. Both connections are checked: the shared one (realtime and
 * cache), and the rate limiters' own (ADR-066). The second one fails silently: the limits then just
 * count per instance.
 */
@Tag("integration")
class RedisTransportSecurityIntegrationTest {

    private static final String PASSWORD = "redis-test-password";

    @TempDir
    static Path directory;

    private static Path trusted;
    private static Path misnamedAuthority;
    private static GenericContainer<?> secure;
    private static GenericContainer<?> misnamed;
    private static GenericContainer<?> plain;

    @BeforeAll
    static void startServers() throws Exception {
        TestCertificate right = TestCertificate.create(directory, "right", "dns:localhost");
        TestCertificate wrongName = TestCertificate.create(directory, "wrong", "dns:redis.example.com");
        trusted = right.certificateFile(directory, "right");
        misnamedAuthority = wrongName.certificateFile(directory, "wrong");
        secure = tls(right);
        misnamed = tls(wrongName);
        plain = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379)
                .withCommand("redis-server", "--requirepass", PASSWORD);
        plain.start();
    }

    @AfterAll
    static void stopServers() {
        for (GenericContainer<?> container : new GenericContainer<?>[] {secure, misnamed, plain}) {
            if (container != null) {
                container.stop();
            }
        }
    }

    @Test
    void bothConnectionsWorkWithThePrivateAuthorityAndThePassword() {
        withBoth(secure, PASSWORD, trusted, templates -> {
            for (StringRedisTemplate template : templates) {
                template.opsForValue().set("key", "value");
                assertThat(template.opsForValue().get("key")).isEqualTo("value");
            }
        });
    }

    @Test
    void aWrongOrMissingPasswordIsRefused() {
        refused(secure, "wrong", trusted);
        refused(secure, "", trusted);
    }

    @Test
    void anUntrustedCertificateIsRefused() {
        refused(secure, PASSWORD, null);                // only the JVM's own authorities
        refused(secure, PASSWORD, misnamedAuthority);   // another private authority
    }

    @Test
    void aTrustedCertificateForAnotherHostIsRefused() {
        refused(misnamed, PASSWORD, misnamedAuthority);
    }

    @Test
    void aServerWithoutTlsIsRefused() {
        refused(plain, PASSWORD, trusted);
    }

    private static void refused(GenericContainer<?> server, String password, Path authority) {
        withBoth(server, password, authority, templates -> {
            for (StringRedisTemplate template : templates) {
                assertThatThrownBy(() -> template.opsForValue().get("key")).isInstanceOf(Exception.class);
            }
        });
    }

    /** The shared connection, then the rate limiters' own. */
    private static void withBoth(GenericContainer<?> server, String password, Path authority,
                                 Consumer<List<StringRedisTemplate>> check) {
        List<String> properties = new ArrayList<>(List.of(
                "NEXUS_REDIS_HOST=" + server.getHost(),
                "NEXUS_REDIS_PORT=" + server.getMappedPort(6379),
                "NEXUS_REDIS_PASSWORD=" + password,
                "NEXUS_REDIS_TLS=true"));
        if (authority != null) {
            properties.add("spring.ssl.bundle.pem.datastores.truststore.certificate=file:" + authority);
            properties.add("spring.data.redis.ssl.bundle=datastores");
        }
        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withConfiguration(AutoConfigurations.of(SslAutoConfiguration.class, DataRedisAutoConfiguration.class))
                .withPropertyValues(properties.toArray(String[]::new))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    LettuceConnectionFactory shared = context.getBean(LettuceConnectionFactory.class);
                    // Only the timeout is longer than the real 250 ms: a first TLS handshake takes a while.
                    RateLimitRedis own = new RateLimitRedis(shared, Duration.ofSeconds(3));
                    try {
                        check.accept(List.of(context.getBean(StringRedisTemplate.class), own.template()));
                    } finally {
                        own.destroy();
                    }
                });
    }

    private static GenericContainer<?> tls(TestCertificate certificate) throws Exception {
        GenericContainer<?> container = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379)
                .withCopyToContainer(Transferable.of(certificate.certificatePem()), "/tls/cert.pem")
                .withCopyToContainer(Transferable.of(certificate.keyPem()), "/tls/key.pem")
                .withCommand("redis-server", "--port", "0", "--tls-port", "6379", "--tls-cert-file", "/tls/cert.pem",
                        "--tls-key-file", "/tls/key.pem", "--tls-ca-cert-file", "/tls/cert.pem",
                        "--tls-auth-clients", "no", "--requirepass", PASSWORD)
                .waitingFor(Wait.forLogMessage(".*Ready to accept connections.*", 1));
        container.start();
        return container;
    }
}
