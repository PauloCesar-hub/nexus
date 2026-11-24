package com.nexus.api.support;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** Tiny real-HTTP client for RANDOM_PORT integration tests. */
public final class HttpApi {

    private final HttpClient http = HttpClient.newHttpClient();
    private final ObjectMapper json;
    private final int port;

    public HttpApi(ObjectMapper json, int port) {
        this.json = json;
        this.port = port;
    }

    public HttpResponse<String> post(String path, Object body) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    public String errorCode(HttpResponse<String> response) {
        return json.readTree(response.body()).get("error").asString();
    }

    public String withoutTimestamp(HttpResponse<String> response) {
        ObjectNode node = (ObjectNode) json.readTree(response.body());
        node.remove("timestamp");
        return node.toString();
    }
}
