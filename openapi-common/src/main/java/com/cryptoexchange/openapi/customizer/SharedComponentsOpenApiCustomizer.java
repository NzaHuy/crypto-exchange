package com.cryptoexchange.openapi.customizer;

import com.cryptoexchange.common.constant.HeaderConstants;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.headers.Header;
import io.swagger.v3.oas.models.media.ArraySchema;
import io.swagger.v3.oas.models.media.BooleanSchema;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springdoc.core.customizers.OpenApiCustomizer;

/**
 * Registers canonical shared OpenAPI {@code components} ({@code schemas}, {@code responses}, {@code
 * headers}, and optional {@code BearerAuth} security scheme) so all services share a single
 * consistent RFC 7807 error, pagination, and rate-limit contract.
 */
public class SharedComponentsOpenApiCustomizer implements OpenApiCustomizer {

    public static final String BEARER_AUTH = "BearerAuth";
    public static final String MEDIA_TYPE_JSON = "application/json";

    public static final String SCHEMA_API_ERROR_RESPONSE = "ApiErrorResponse";
    public static final String SCHEMA_VALIDATION_ERROR = "ValidationError";
    public static final String SCHEMA_PAGINATION_META = "PaginationMeta";

    public static final String REF_API_ERROR_RESPONSE =
            "#/components/schemas/" + SCHEMA_API_ERROR_RESPONSE;
    public static final String REF_VALIDATION_ERROR =
            "#/components/schemas/" + SCHEMA_VALIDATION_ERROR;

    public static final String HEADER_RATE_LIMIT_LIMIT = HeaderConstants.X_RATE_LIMIT_LIMIT;
    public static final String HEADER_RATE_LIMIT_REMAINING = HeaderConstants.X_RATE_LIMIT_REMAINING;
    public static final String HEADER_RATE_LIMIT_RESET = HeaderConstants.X_RATE_LIMIT_RESET;
    public static final String HEADER_RETRY_AFTER = "Retry-After";

    public static final String REF_HEADER_RATE_LIMIT_LIMIT =
            "#/components/headers/" + HEADER_RATE_LIMIT_LIMIT;
    public static final String REF_HEADER_RATE_LIMIT_REMAINING =
            "#/components/headers/" + HEADER_RATE_LIMIT_REMAINING;
    public static final String REF_HEADER_RATE_LIMIT_RESET =
            "#/components/headers/" + HEADER_RATE_LIMIT_RESET;
    public static final String REF_HEADER_RETRY_AFTER =
            "#/components/headers/" + HEADER_RETRY_AFTER;

    public static final String RESPONSE_BAD_REQUEST = "BadRequest";
    public static final String RESPONSE_UNAUTHORIZED = "Unauthorized";
    public static final String RESPONSE_TOO_MANY_REQUESTS = "TooManyRequests";
    public static final String RESPONSE_SERVICE_UNAVAILABLE = "ServiceUnavailable";
    public static final String RESPONSE_INTERNAL_SERVER_ERROR = "InternalServerError";

    public static final String REF_BAD_REQUEST = "#/components/responses/" + RESPONSE_BAD_REQUEST;
    public static final String REF_UNAUTHORIZED = "#/components/responses/" + RESPONSE_UNAUTHORIZED;
    public static final String REF_TOO_MANY_REQUESTS =
            "#/components/responses/" + RESPONSE_TOO_MANY_REQUESTS;
    public static final String REF_SERVICE_UNAVAILABLE =
            "#/components/responses/" + RESPONSE_SERVICE_UNAVAILABLE;
    public static final String REF_INTERNAL_SERVER_ERROR =
            "#/components/responses/" + RESPONSE_INTERNAL_SERVER_ERROR;

    private final boolean includeBearerAuth;
    private final boolean includeRateLimitComponents;

    public SharedComponentsOpenApiCustomizer(
            boolean includeBearerAuth, boolean includeRateLimitComponents) {
        this.includeBearerAuth = includeBearerAuth;
        this.includeRateLimitComponents = includeRateLimitComponents;
    }

    public static SharedComponentsOpenApiCustomizer forExternal(boolean includeBearerAuth) {
        return new SharedComponentsOpenApiCustomizer(includeBearerAuth, true);
    }

    public static SharedComponentsOpenApiCustomizer forInternal() {
        return new SharedComponentsOpenApiCustomizer(false, false);
    }

    @Override
    public void customise(OpenAPI openApi) {
        Components components = openApi.getComponents();
        if (components == null) {
            components = new Components();
            openApi.setComponents(components);
        }

        registerSchemas(components);
        if (includeRateLimitComponents) {
            registerHeaders(components);
        }
        registerResponses(components);
        configureSecurity(openApi, components);
    }

    private void registerSchemas(Components components) {
        components.addSchemas(SCHEMA_VALIDATION_ERROR, buildValidationErrorSchema());
        components.addSchemas(SCHEMA_API_ERROR_RESPONSE, buildApiErrorResponseSchema());
        components.addSchemas(SCHEMA_PAGINATION_META, buildPaginationMetaSchema());
    }

    private void registerHeaders(Components components) {
        components.addHeaders(
                HEADER_RATE_LIMIT_LIMIT,
                new Header()
                        .description("Maximum number of requests allowed in the current window.")
                        .schema(new IntegerSchema().example(1200)));
        components.addHeaders(
                HEADER_RATE_LIMIT_REMAINING,
                new Header()
                        .description("Remaining requests available in the current window.")
                        .schema(new IntegerSchema().example(1199)));
        components.addHeaders(
                HEADER_RATE_LIMIT_RESET,
                new Header()
                        .description("Unix epoch timestamp (seconds) when the rate limit resets.")
                        .schema(new IntegerSchema().format("int64").example(1735300000L)));
        components.addHeaders(
                HEADER_RETRY_AFTER,
                new Header()
                        .description("Seconds to wait before retrying after a 429 response.")
                        .schema(new IntegerSchema().example(1)));
    }

    private void registerResponses(Components components) {
        components.addResponses(
                RESPONSE_BAD_REQUEST,
                jsonErrorResponse(
                        "Invalid request payload, parameters, or business rule violation."));
        if (includeBearerAuth) {
            components.addResponses(
                    RESPONSE_UNAUTHORIZED,
                    jsonErrorResponse("Missing, expired, or invalid Bearer Access Token."));
        }
        if (includeRateLimitComponents) {
            ApiResponse tooManyRequests =
                    jsonErrorResponse("Rate limit exceeded. Retry after the indicated backoff.");
            Map<String, Header> headers = new LinkedHashMap<>();
            headers.put(HEADER_RATE_LIMIT_LIMIT, new Header().$ref(REF_HEADER_RATE_LIMIT_LIMIT));
            headers.put(
                    HEADER_RATE_LIMIT_REMAINING,
                    new Header().$ref(REF_HEADER_RATE_LIMIT_REMAINING));
            headers.put(HEADER_RATE_LIMIT_RESET, new Header().$ref(REF_HEADER_RATE_LIMIT_RESET));
            headers.put(HEADER_RETRY_AFTER, new Header().$ref(REF_HEADER_RETRY_AFTER));
            tooManyRequests.setHeaders(headers);
            components.addResponses(RESPONSE_TOO_MANY_REQUESTS, tooManyRequests);

            components.addResponses(
                    RESPONSE_SERVICE_UNAVAILABLE,
                    jsonErrorResponse(
                            "Service temporarily unavailable (e.g., fail-closed rate limiter or dependency outage)."));
        }
        components.addResponses(
                RESPONSE_INTERNAL_SERVER_ERROR,
                jsonErrorResponse("Unexpected internal server error."));
    }

    private void configureSecurity(OpenAPI openApi, Components components) {
        if (includeBearerAuth) {
            components.addSecuritySchemes(
                    BEARER_AUTH,
                    new SecurityScheme()
                            .type(SecurityScheme.Type.HTTP)
                            .scheme("bearer")
                            .bearerFormat("JWT")
                            .description("RS256 JWT Access Token issued by Auth Service."));
            openApi.setSecurity(
                    new ArrayList<>(List.of(new SecurityRequirement().addList(BEARER_AUTH))));
        } else {
            if (components.getSecuritySchemes() != null) {
                components.getSecuritySchemes().remove(BEARER_AUTH);
                if (components.getSecuritySchemes().isEmpty()) {
                    components.setSecuritySchemes(null);
                }
            }
            openApi.setSecurity(null);
        }
    }

    public static ApiResponse jsonErrorResponse(String description) {
        return new ApiResponse()
                .description(description)
                .content(
                        new Content()
                                .addMediaType(
                                        MEDIA_TYPE_JSON,
                                        new MediaType()
                                                .schema(
                                                        new Schema<>()
                                                                .$ref(REF_API_ERROR_RESPONSE))));
    }

    private static ObjectSchema buildValidationErrorSchema() {
        ObjectSchema schema = new ObjectSchema();
        schema.setDescription("Field-level input validation failure detail.");
        schema.addProperty(
                "field",
                new StringSchema()
                        .description("Name of the invalid request field or parameter.")
                        .example("price"));
        schema.addProperty(
                "message",
                new StringSchema()
                        .description("Human-readable validation error description.")
                        .example("must be greater than 0"));
        schema.addProperty(
                "rejectedValue",
                new Schema<>()
                        .nullable(true)
                        .description(
                                "Rejected input value (masked as [PROTECTED] for sensitive fields)."));
        schema.setRequired(new ArrayList<>(List.of("field", "message")));
        return schema;
    }

    private static ObjectSchema buildApiErrorResponseSchema() {
        ObjectSchema schema = new ObjectSchema();
        schema.setDescription(
                "Standard error response envelope returned across all API endpoints.");
        schema.addProperty(
                "status", new IntegerSchema().description("HTTP status code.").example(400));
        schema.addProperty(
                "code",
                new StringSchema()
                        .description("Machine-readable domain error code.")
                        .example("INVALID_INPUT"));
        schema.addProperty(
                "message",
                new StringSchema()
                        .description("Human-readable error summary.")
                        .example("Request validation failed"));
        schema.addProperty(
                "timestamp",
                new IntegerSchema()
                        .format("int64")
                        .description("Unix epoch timestamp in milliseconds.")
                        .example(1735300000000L));
        schema.addProperty(
                "path",
                new StringSchema()
                        .nullable(true)
                        .description("Request URI path that produced the error.")
                        .example("/api/v1/trading/orders"));
        schema.addProperty(
                "traceId",
                new StringSchema()
                        .nullable(true)
                        .description("Distributed trace correlation identifier.")
                        .example("4bf92f3577b34da6a3ce929d0e0e4736"));
        schema.addProperty(
                "errors",
                new ArraySchema()
                        .description("Field-level validation errors, if applicable.")
                        .items(new Schema<>().$ref(REF_VALIDATION_ERROR)));
        schema.setRequired(
                new ArrayList<>(List.of("status", "code", "message", "timestamp", "errors")));
        return schema;
    }

    private static ObjectSchema buildPaginationMetaSchema() {
        ObjectSchema schema = new ObjectSchema();
        schema.setDescription("Cursor-based pagination metadata.");
        schema.addProperty(
                "nextCursor",
                new StringSchema()
                        .nullable(true)
                        .description(
                                "Opaque cursor token for fetching the next page, or null when no further pages exist.")
                        .example("eyJpZCI6IjAxOTM2..."));
        schema.addProperty(
                "hasMore",
                new BooleanSchema()
                        .description("Whether additional records exist beyond this page.")
                        .example(true));
        schema.setRequired(new ArrayList<>(List.of("hasMore")));
        return schema;
    }
}
