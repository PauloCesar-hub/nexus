package com.nexus.api.shared.infrastructure.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nexus.api.shared.application.mail.MailDeliveryException;
import com.nexus.api.shared.application.mail.MailMessage;
import com.nexus.api.support.Mailpit;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.Base64;
import java.util.UUID;
import java.util.function.Consumer;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.mail.autoconfigure.MailSenderAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;

/**
 * The SMTP settings of the real {@code application.yml} against real servers (ADR-019): with a
 * username and NEXUS_MAIL_STARTTLS on, a mail leaves only over verified TLS and after a login. The mails carry single-use tokens, so every other case must deliver NOTHING.
 */
@Tag("integration")
class SmtpTransportSecurityIntegrationTest {

    private static final String IMAGE = "axllent/mailpit:v1.34.0";
    private static final String USER = "relay-user";
    private static final String PASSWORD = "relay-password";

    @TempDir
    static Path directory;

    private static Certificate right;
    private static Certificate wrongName;
    private static GenericContainer<?> secure;
    private static GenericContainer<?> misnamed;
    private static GenericContainer<?> plain;

    @BeforeAll
    static void startServers() throws Exception {
        right = Certificate.create("right", "dns:localhost");
        wrongName = Certificate.create("wrong", "dns:mail.example.com");
        secure = tlsServer(right);
        misnamed = tlsServer(wrongName);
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
    void aMailLeavesOverVerifiedTlsAfterALogin() {
        String to = recipient();
        withSender(secure, PASSWORD, right, sender -> {
            sender.send(message(to));
            assertThat(inbox(secure).await(to, "subject").text()).contains("body");
        });
    }

    @Test
    void aWrongPasswordDeliversNothing() {
        refused(secure, "not-the-password", right);
    }

    @Test
    void anUntrustedCertificateDeliversNothing() {
        refused(secure, PASSWORD, null);
    }

    @Test
    void aTrustedCertificateForAnotherHostDeliversNothing() {
        refused(misnamed, PASSWORD, wrongName);
    }

    @Test
    void aServerWithoutStartTlsDeliversNothing() {
        refused(plain, PASSWORD, right);
    }

    private static void refused(GenericContainer<?> server, String password, Certificate trusted) {
        String to = recipient();
        withSender(server, password, trusted, sender ->
                assertThatThrownBy(() -> sender.send(message(to))).isInstanceOf(MailDeliveryException.class));
        assertThat(inbox(server).count(to)).isZero();
    }

    private static void withSender(GenericContainer<?> server, String password, Certificate trusted,
                                   Consumer<SmtpMailSender> check) {
        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withConfiguration(AutoConfigurations.of(MailSenderAutoConfiguration.class))
                .withPropertyValues(
                        "NEXUS_MAIL_HOST=" + server.getHost(),
                        "NEXUS_MAIL_PORT=" + server.getMappedPort(1025),
                        "NEXUS_MAIL_USERNAME=" + USER,
                        "NEXUS_MAIL_PASSWORD=" + password,
                        "NEXUS_MAIL_STARTTLS=true")
                .run(context -> {
                    JavaMailSenderImpl javaMail = context.getBean(JavaMailSenderImpl.class);
                    if (trusted != null) {
                        // Only WHICH authority is trusted; every check stays as configured.
                        javaMail.getJavaMailProperties().put("mail.smtp.ssl.socketFactory",
                                trusted.trustingContext().getSocketFactory());
                    }
                    check.accept(new SmtpMailSender(javaMail, "Nexus <no-reply@example.com>"));
                });
    }

    private static GenericContainer<?> server() {
        return new GenericContainer<>(IMAGE).withExposedPorts(1025, 8025)
                .waitingFor(Wait.forHttp("/readyz").forPort(8025));
    }

    private static GenericContainer<?> tlsServer(Certificate certificate) throws Exception {
        GenericContainer<?> container = server()
                .withCopyToContainer(Transferable.of(certificate.certificatePem()), "/tls/cert.pem")
                .withCopyToContainer(Transferable.of(certificate.keyPem()), "/tls/key.pem")
                .withEnv("MP_SMTP_TLS_CERT", "/tls/cert.pem")
                .withEnv("MP_SMTP_TLS_KEY", "/tls/key.pem")
                .withEnv("MP_SMTP_AUTH", USER + ":" + PASSWORD);
        container.start();
        return container;
    }

    private static Mailpit inbox(GenericContainer<?> server) {
        return new Mailpit("http://" + server.getHost() + ":" + server.getMappedPort(8025));
    }

    private static String recipient() {
        return "smtp-" + UUID.randomUUID() + "@example.com";
    }

    private static MailMessage message(String to) {
        return new MailMessage(to, "subject", "body");
    }

    /** A throwaway self-signed certificate, generated for this run by the JDK's keytool. */
    private record Certificate(KeyStore store) {

        private static final char[] STORE_PASSWORD = "changeit".toCharArray();

        static Certificate create(String name, String subjectAlternativeName) throws Exception {
            Path file = directory.resolve(name + ".p12");
            Process keytool = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
                    "-genkeypair", "-alias", "smtp", "-keyalg", "RSA", "-keysize", "2048", "-validity", "2",
                    "-dname", "CN=" + name, "-ext", "san=" + subjectAlternativeName,
                    "-keystore", file.toString(), "-storetype", "PKCS12", "-storepass", new String(STORE_PASSWORD))
                    .redirectErrorStream(true).redirectOutput(directory.resolve(name + ".log").toFile()).start();
            assertThat(keytool.waitFor()).as("keytool").isZero();
            KeyStore store = KeyStore.getInstance("PKCS12");
            try (InputStream in = Files.newInputStream(file)) {
                store.load(in, STORE_PASSWORD);
            }
            return new Certificate(store);
        }

        String certificatePem() throws Exception {
            return pem("CERTIFICATE", store.getCertificate("smtp").getEncoded());
        }

        String keyPem() throws Exception {
            return pem("PRIVATE KEY", store.getKey("smtp", STORE_PASSWORD).getEncoded());
        }

        SSLContext trustingContext() throws Exception {
            KeyStore trusted = KeyStore.getInstance("PKCS12");
            trusted.load(null, null);
            trusted.setCertificateEntry("smtp", store.getCertificate("smtp"));
            TrustManagerFactory managers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            managers.init(trusted);
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(null, managers.getTrustManagers(), null);
            return context;
        }

        private static String pem(String type, byte[] der) {
            return "-----BEGIN " + type + "-----\n" + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(der)
                    + "\n-----END " + type + "-----\n";
        }
    }
}
