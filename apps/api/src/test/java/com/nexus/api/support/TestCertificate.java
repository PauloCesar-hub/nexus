package com.nexus.api.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.Base64;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;

/**
 * A throwaway self-signed certificate, generated for this run by the JDK's keytool. It is its own
 * authority: trusting it is like trusting a private CA.
 */
public record TestCertificate(KeyStore store) {

    private static final char[] STORE_PASSWORD = "changeit".toCharArray();

    /** @param subjectAlternativeName e.g. {@code dns:localhost} */
    public static TestCertificate create(Path directory, String name, String subjectAlternativeName) throws Exception {
        Path file = directory.resolve(name + ".p12");
        Process keytool = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
                "-genkeypair", "-alias", "server", "-keyalg", "RSA", "-keysize", "2048", "-validity", "2",
                "-dname", "CN=" + name, "-ext", "san=" + subjectAlternativeName,
                "-keystore", file.toString(), "-storetype", "PKCS12", "-storepass", new String(STORE_PASSWORD))
                .redirectErrorStream(true).redirectOutput(directory.resolve(name + ".log").toFile()).start();
        assertThat(keytool.waitFor()).as("keytool").isZero();
        KeyStore store = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(file)) {
            store.load(in, STORE_PASSWORD);
        }
        return new TestCertificate(store);
    }

    public String certificatePem() throws Exception {
        return pem("CERTIFICATE", store.getCertificate("server").getEncoded());
    }

    /** The certificate as a file, for clients that read the authority from disk. */
    public Path certificateFile(Path directory, String name) throws Exception {
        return Files.writeString(directory.resolve(name + ".crt"), certificatePem());
    }

    public String keyPem() throws Exception {
        return pem("PRIVATE KEY", store.getKey("server", STORE_PASSWORD).getEncoded());
    }

    public SSLContext trustingContext() throws Exception {
        KeyStore trusted = KeyStore.getInstance("PKCS12");
        trusted.load(null, null);
        trusted.setCertificateEntry("server", store.getCertificate("server"));
        TrustManagerFactory managers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        managers.init(trusted);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, managers.getTrustManagers(), null);
        return context;
    }

    private static String pem(String type, byte[] der) {
        return "-----BEGIN " + type + "-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII)).encodeToString(der)
                + "\n-----END " + type + "-----\n";
    }
}
