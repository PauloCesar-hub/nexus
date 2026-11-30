package com.nexus.api.support;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads the mailbox of the test Mailpit (ADR-019) through its HTTP API.
 * Mail is sent asynchronously after commit, so lookups poll with a deadline.
 * Every test uses unique addresses, so no cleanup between tests is needed.
 */
public final class Mailpit {

    private static final Pattern TOKEN = Pattern.compile("token=([A-Za-z0-9_-]{43})");

    private final String baseUrl;
    private final HttpClient http = HttpClient.newHttpClient();
    private final ObjectMapper json = JsonMapper.builder().build();

    public Mailpit(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    /** The newest message to {@code to} whose subject contains {@code subject}; fails after 10 s. */
    public Message await(String to, String subject) {
        Instant deadline = Instant.now().plusSeconds(10);
        while (Instant.now().isBefore(deadline)) {
            Message found = find(to, subject);
            if (found != null) {
                return found;
            }
            pause(Duration.ofMillis(100));
        }
        throw new AssertionError("no e-mail to " + to + " with subject containing '" + subject + "'");
    }

    /** Number of messages to {@code to} (for "nothing was sent" checks, call after a settle delay). */
    public int count(String to) {
        return get("/api/v1/search?query=" + encode("to:\"" + to + "\"")).get("messages_count").asInt();
    }

    /** Waits long enough for an asynchronous after-commit send to have happened, if one was going to. */
    public static void settle() {
        pause(Duration.ofSeconds(1));
    }

    private Message find(String to, String subject) {
        for (JsonNode summary : get("/api/v1/search?query=" + encode("to:\"" + to + "\"")).get("messages")) {
            if (summary.get("Subject").asString().contains(subject)) {
                JsonNode full = get("/api/v1/message/" + summary.get("ID").asString());
                return new Message(full.get("Subject").asString(), full.get("Text").asString());
            }
        }
        return null;
    }

    private JsonNode get(String path) {
        try {
            HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create(baseUrl + path)).build(),
                    HttpResponse.BodyHandlers.ofString());
            return json.readTree(r.body());
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static String encode(String s) {
        return java.net.URLEncoder.encode(s, java.nio.charset.StandardCharsets.UTF_8);
    }

    private static void pause(Duration d) {
        try {
            Thread.sleep(d);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public record Message(String subject, String text) {

        /** The one-time token from the link in the body. */
        public String token() {
            Matcher m = TOKEN.matcher(text);
            if (!m.find()) {
                throw new AssertionError("no token link in: " + subject);
            }
            return m.group(1);
        }
    }
}
