package com.nexus.api.shared.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nexus.api.support.TestCertificate;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;

/**
 * ADR-072: what {@code DataStoreTransportGuard} demands (sslmode=verify-full) really refuses these
 * servers, with the driver the application uses.
 */
@Tag("integration")
class PostgresTransportSecurityIntegrationTest {

    private static final String PASSWORD = "postgres-test-password";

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
        TestCertificate wrongName = TestCertificate.create(directory, "wrong", "dns:db.example.com");
        trusted = right.certificateFile(directory, "right");
        misnamedAuthority = wrongName.certificateFile(directory, "wrong");
        secure = tls(right);
        misnamed = tls(wrongName);
        plain = server();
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
    void aVerifiedConnectionIsEncrypted() throws Exception {
        try (Connection connection = connect(secure, trusted, PASSWORD);
             ResultSet ssl = connection.createStatement().executeQuery(
                     "SELECT ssl FROM pg_stat_ssl WHERE pid = pg_backend_pid()")) {
            assertThat(ssl.next()).isTrue();
            assertThat(ssl.getBoolean(1)).isTrue();
        }
    }

    /**
     * The controls show that each server works without the one protection under test. The driver's
     * messages depend on the machine's language, so they are not compared.
     */
    @Test
    void anUntrustedCertificateAnotherHostNoTlsOrAWrongPasswordIsRefused() throws Exception {
        connect(secure, trusted, PASSWORD).close();
        assertRefused(secure, misnamedAuthority, PASSWORD);
        assertRefused(secure, trusted, "wrong");

        connect(misnamed, misnamedAuthority, PASSWORD, "verify-ca").close();   // only the host name is wrong
        assertRefused(misnamed, misnamedAuthority, PASSWORD);

        connect(plain, trusted, PASSWORD, "disable").close();
        assertRefused(plain, trusted, PASSWORD);
    }

    private static void assertRefused(GenericContainer<?> server, Path authority, String password) {
        assertThatThrownBy(() -> connect(server, authority, password).close()).isInstanceOf(SQLException.class);
    }

    private static Connection connect(GenericContainer<?> server, Path authority, String password) throws SQLException {
        return connect(server, authority, password, "verify-full");
    }

    private static Connection connect(GenericContainer<?> server, Path authority, String password, String mode)
            throws SQLException {
        return DriverManager.getConnection("jdbc:postgresql://" + server.getHost() + ":" + server.getMappedPort(5432)
                + "/nexus?sslmode=" + mode + "&sslrootcert=" + authority, "nexus", password);
    }

    private static GenericContainer<?> server() {
        return new GenericContainer<>("pgvector/pgvector:0.8.1-pg16").withExposedPorts(5432)
                .withEnv("POSTGRES_DB", "nexus").withEnv("POSTGRES_USER", "nexus").withEnv("POSTGRES_PASSWORD", PASSWORD)
                // Twice: the image first starts a temporary server to create the database.
                .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*", 2));
    }

    private static GenericContainer<?> tls(TestCertificate certificate) throws Exception {
        GenericContainer<?> container = server()
                .withCopyToContainer(Transferable.of(certificate.certificatePem()), "/tls/cert.pem")
                .withCopyToContainer(Transferable.of(certificate.keyPem()), "/tls/key.pem")
                // PostgreSQL refuses a key that others can read, or that it does not own.
                .withCreateContainerCmdModifier(command -> command.withEntrypoint("sh", "-c",
                        "install -o postgres -g postgres -m 600 /tls/key.pem /var/lib/postgresql/server.key && "
                                + "exec docker-entrypoint.sh postgres -c ssl=on -c ssl_cert_file=/tls/cert.pem "
                                + "-c ssl_key_file=/var/lib/postgresql/server.key"));
        container.start();
        return container;
    }
}
