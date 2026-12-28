package com.cryptoexchange.openapi.customizer;

import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.web.method.HandlerMethod;

/**
 * Automatically attaches standard {@code 400}, {@code 500}, and (for authenticated operations)
 * {@code 401} response {@code $ref} entries without overriding explicit declarations.
 */
public class DefaultErrorResponsesOperationCustomizer implements OperationCustomizer {

    private final boolean attachUnauthorized;

    public DefaultErrorResponsesOperationCustomizer(boolean attachUnauthorized) {
        this.attachUnauthorized = attachUnauthorized;
    }

    @Override
    public Operation customize(Operation operation, HandlerMethod handlerMethod) {
        ApiResponses responses = operation.getResponses();
        if (responses == null) {
            responses = new ApiResponses();
            operation.setResponses(responses);
        }

        responses.putIfAbsent(
                "400", new ApiResponse().$ref(SharedComponentsOpenApiCustomizer.REF_BAD_REQUEST));

        if (attachUnauthorized
                && !PublicEndpointOperationCustomizer.isPublicEndpoint(handlerMethod)) {
            responses.putIfAbsent(
                    "401",
                    new ApiResponse().$ref(SharedComponentsOpenApiCustomizer.REF_UNAUTHORIZED));
        }

        responses.putIfAbsent(
                "500",
                new ApiResponse()
                        .$ref(SharedComponentsOpenApiCustomizer.REF_INTERNAL_SERVER_ERROR));

        return operation;
    }
}
