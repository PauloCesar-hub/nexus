package com.nexus.api.shared.infrastructure.openapi;

import com.nexus.api.shared.security.PublicEndpoints;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.examples.Example;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import io.swagger.v3.oas.models.media.ArraySchema;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import java.util.List;
import java.util.Map;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The OpenAPI contract (ADR-051). Generated from the controllers; the committed copy in
 * {@code docs/api/openapi.json} is the versioned contract, and
 * {@code OpenApiContractIntegrationTest} fails when they differ.
 *
 * <p>Deny-by-default (ADR-005) is mirrored: every operation requires the bearer JWT except
 * those {@link PublicEndpoints} lists - one source of truth, so the document cannot claim
 * an endpoint is public when the filter would 401 it, or the other way round.
 */
@Configuration(proxyBeanMethods = false)
public class OpenApiConfig {

    static final String BEARER = "bearer";
    static final String PROBLEM = "Problem";

    /** ADR-014/022: byte-identical whether the resource does not exist or the caller may not see it. */
    private static final Example NOT_FOUND = new Example()
            .summary("404 - does not exist OR not visible to you: the same body, by design (no tenant leak)")
            .value(Map.of("timestamp", "2026-01-01T00:00:00Z", "status", 404, "error", "project_not_found",
                    "message", "Project not found."));

    /** ADR-002: optimistic locking - reload, re-apply, retry with the current version. */
    private static final Example VERSION_CONFLICT = new Example()
            .summary("409 - someone changed it since you read it; retry with currentVersion")
            .value(Map.of("timestamp", "2026-01-01T00:00:00Z", "status", 409, "error", "version_conflict",
                    "message", "This issue was modified by someone else since you last read it", "currentVersion", 4));

    @Bean
    OpenAPI nexusOpenApi(@Value("${nexus.api.version:1.0.0}") String version) {
        return new OpenAPI()
                .info(new Info().title("Nexus API").version(version)
                        .description("Multi-tenant engineering and operations platform. Errors follow ADR-010: "
                                + "a stable `error` code and an English `message`; clients key on codes.")
                        .license(new License().name("Proprietary")))
                .components(new Components().addSecuritySchemes(BEARER, new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT")))
                .addSecurityItem(new SecurityRequirement().addList(BEARER));
    }

    /**
     * Stable, unique operation ids: {@code <controller without "Controller">_<method>}, e.g.
     * {@code Incidents_list}. springdoc's default ({@code list_1}, {@code list_2}...) depends on
     * registration order, so adding a controller would rename other operations in generated clients.
     */
    @Bean
    OperationCustomizer stableOperationIds() {
        return (operation, handler) -> {
            String controller = handler.getBeanType().getSimpleName().replaceFirst("Controller$", "");
            return operation.operationId(controller + "_" + handler.getMethod().getName()).tags(List.of(controller));
        };
    }

    /**
     * Security and errors, the same for every operation:
     * <ul>
     *   <li>public operations ({@link PublicEndpoints}) carry an EMPTY security list; the
     *       others get the global bearer requirement and a 401;</li>
     *   <li>every operation may answer 429 (rate limits, ADR-035/036/037);</li>
     *   <li>{@code default}: any other status is a {@code Problem} (ADR-010) - clients key on
     *       its {@code error} code. Codes per endpoint are in the ADRs, not enumerated here.</li>
     * </ul>
     */
    @Bean
    OpenApiCustomizer securityAndErrors() {
        return openApi -> {
            openApi.getComponents().addSchemas(PROBLEM, problemSchema());
            openApi.getPaths().forEach((path, item) -> item.readOperationsMap().forEach((method, op) -> {
                ApiResponses responses = op.getResponses();
                if (PublicEndpoints.isPublic(method.name(), path)) {
                    op.setSecurity(List.of());
                } else {
                    responses.addApiResponse("401", problem("Missing, invalid or expired access token"));
                }
                responses.addApiResponse("429", problem("Rate limited; see the Retry-After header"));
                responses.addApiResponse("default", problem("Error (ADR-010): a stable `error` code and a message")
                        .content(new Content().addMediaType("application/json", new MediaType()
                                .schema(new Schema<>().$ref("#/components/schemas/" + PROBLEM))
                                .addExamples("not_found", NOT_FOUND)
                                .addExamples("version_conflict", VERSION_CONFLICT))));
            }));
        };
    }

    private static ApiResponse problem(String description) {
        return new ApiResponse().description(description).content(new Content().addMediaType("application/json",
                new MediaType().schema(new Schema<>().$ref("#/components/schemas/" + PROBLEM))));
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static Schema problemSchema() {
        Schema fieldError = new ObjectSchema()
                .addProperty("field", new StringSchema())
                .addProperty("code", new StringSchema())
                .addProperty("message", new StringSchema());
        return new ObjectSchema()
                .description("Every error body (ADR-010). Some codes add fields (e.g. currentVersion, allowed).")
                .addProperty("timestamp", new StringSchema().format("date-time"))
                .addProperty("status", new IntegerSchema())
                .addProperty("error", new StringSchema().pattern("^[a-z_]{1,40}$")
                        .description("Stable machine-readable code"))
                .addProperty("message", new StringSchema().description("English, for humans"))
                .addProperty("fieldErrors", new ArraySchema().items(fieldError)
                        .description("Validation errors, sorted (validation_failed only)"))
                .required(List.of("timestamp", "status", "error", "message"));
    }
}
