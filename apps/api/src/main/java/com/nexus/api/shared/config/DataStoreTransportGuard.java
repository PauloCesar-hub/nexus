package com.nexus.api.shared.config;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.context.EnvironmentAware;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Refuses to start unless PostgreSQL and Redis use a password and VERIFIED TLS (threat model R2,
 * ADR-072). Both hold every tenant's data.
 *
 * <p>A {@link BeanFactoryPostProcessor}, because it must run before ANY bean is created: Flyway and
 * the pool connect while the context starts, and would already have sent the password in plain
 * text. (The driver sends it as a SCRAM proof, but a server in the middle can ask for plain text.)
 *
 * <p>Secure by default, whatever the profile is called. The exceptions are pure dev/test profiles,
 * as in {@code JwtSecretGuard}, and {@value #ALLOW}=true for local stacks and labs. That setting is
 * logged, and {@code policy.py} refuses it in the production manifests.
 *
 * <p>Messages name settings and never show their values: a JDBC URL can contain a password.
 */
@Component
public class DataStoreTransportGuard implements BeanFactoryPostProcessor, EnvironmentAware {

    static final String ALLOW = "nexus.security.allow-unprotected-data-stores";

    private static final Logger log = LoggerFactory.getLogger(DataStoreTransportGuard.class);
    private static final Set<String> DEVELOPMENT_PROFILES = Set.of("dev", "test");
    /** The default in application.yml: public, so it protects nothing. */
    private static final String PUBLIC_PASSWORD = "nexus_local_dev";
    /** Uses the JVM's authorities, and sslmode=verify-full still checks the host name. */
    private static final String JVM_TRUST_FACTORY = "org.postgresql.ssl.DefaultJavaSSLFactory";
    private static final List<String> JDBC_URLS = List.of("spring.datasource.url",
            "spring.datasource.hikari.jdbc-url", "spring.flyway.url");
    private static final List<String> REDIS_USERS = List.of("nexus.realtime.fanout", "nexus.cache.invalidation",
            "nexus.rate-limit.store");

    private Environment environment;

    @Override
    public void setEnvironment(Environment environment) {
        this.environment = environment;
    }

    @Override
    public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) {
        check(environment);
    }

    static void check(Environment environment) {
        String[] profiles = environment.getActiveProfiles();
        if (profiles.length > 0 && Arrays.stream(profiles).allMatch(DEVELOPMENT_PROFILES::contains)) {
            return;
        }
        List<String> problems = problems(environment);
        if (problems.isEmpty()) {
            return;
        }
        if (environment.getProperty(ALLOW, Boolean.class, false)) {
            log.warn("PostgreSQL or Redis is not protected, and {}=true allows it. Never do this with real data: {}",
                    ALLOW, problems);
            return;
        }
        throw new IllegalStateException("Refusing to start: PostgreSQL and Redis need a password and verified TLS "
                + "(docs/operations/data-stores.md). Problems: " + String.join("; ", problems)
                + ". Only for a local or test environment: NEXUS_ALLOW_UNPROTECTED_DATA_STORES=true");
    }

    static List<String> problems(Environment environment) {
        List<String> problems = new ArrayList<>();
        for (String name : JDBC_URLS) {
            String url = environment.getProperty(name, "");
            if (!url.isBlank()) {
                jdbc(name, url, problems);
            }
        }
        if (!environment.getProperty("spring.datasource.jndi-name", "").isBlank()) {
            problems.add("spring.datasource.jndi-name cannot be checked");
        }
        for (String name : List.of("spring.datasource.password", "spring.flyway.password")) {
            password(name, environment, problems);
        }
        if (REDIS_USERS.stream().anyMatch(name -> "redis".equalsIgnoreCase(environment.getProperty(name)))) {
            redis(environment, problems);
        }
        return problems;
    }

    private static void password(String name, Environment environment, List<String> problems) {
        String password = environment.getProperty(name, "");
        if (password.isBlank() || password.equals(PUBLIC_PASSWORD)) {
            problems.add(name + " is empty or the public default");
        }
    }

    private static void jdbc(String name, String url, List<String> problems) {
        int question = url.indexOf('?');
        boolean verified = false;
        for (String parameter : question < 0 ? new String[0] : url.substring(question + 1).split("&")) {
            String[] pair = parameter.split("=", 2);
            String value = pair.length < 2 ? "" : URLDecoder.decode(pair[1], StandardCharsets.UTF_8);
            switch (URLDecoder.decode(pair[0], StandardCharsets.UTF_8)) {
                case "sslmode" -> {
                    verified = value.equals("verify-full");
                    if (!verified) {   // the driver uses the LAST one: any other value is refused, wherever it is
                        problems.add(name + " has an sslmode other than verify-full");
                        return;
                    }
                }
                case "sslfactory" -> {
                    if (!value.equals(JVM_TRUST_FACTORY)) {
                        problems.add(name + " has an sslfactory that may not verify certificates");
                    }
                }
                // Each of these can replace or skip the checks of verify-full.
                case "sslhostnameverifier", "socketFactory", "service" ->
                        problems.add(name + " has a parameter that can weaken TLS: " + pair[0]);
                default -> {
                }
            }
        }
        if (!verified) {
            problems.add(name + " needs sslmode=verify-full");
        }
    }

    private static void redis(Environment environment, List<String> problems) {
        if (!environment.getProperty("spring.data.redis.url", "").isBlank()) {
            problems.add("spring.data.redis.url overrides the host, password and TLS settings: use those instead");
        }
        if (!environment.getProperty("spring.data.redis.ssl.enabled", Boolean.class, false)) {
            problems.add("spring.data.redis.ssl.enabled (NEXUS_REDIS_TLS) must be true");
        }
        if (environment.getProperty("spring.data.redis.password", "").isBlank()) {
            problems.add("spring.data.redis.password (NEXUS_REDIS_PASSWORD) is empty");
        }
    }
}
