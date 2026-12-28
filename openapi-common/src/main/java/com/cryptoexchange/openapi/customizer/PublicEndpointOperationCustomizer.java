package com.cryptoexchange.openapi.customizer;

import com.cryptoexchange.openapi.annotation.PublicEndpoint;
import io.swagger.v3.oas.models.Operation;
import java.util.ArrayList;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.web.method.HandlerMethod;

/**
 * Applies explicit {@code security: []} to operations annotated with {@link PublicEndpoint} (at
 * method or class level) when global {@code BearerAuth} is enabled. When global {@code BearerAuth}
 * is disabled, leaves {@code operation.security} unset to keep public-only specs clean.
 */
public class PublicEndpointOperationCustomizer implements OperationCustomizer {

    private final boolean bearerAuthEnabled;

    public PublicEndpointOperationCustomizer(boolean bearerAuthEnabled) {
        this.bearerAuthEnabled = bearerAuthEnabled;
    }

    @Override
    public Operation customize(Operation operation, HandlerMethod handlerMethod) {
        if (bearerAuthEnabled && isPublicEndpoint(handlerMethod)) {
            operation.setSecurity(new ArrayList<>());
        }
        return operation;
    }

    public static boolean isPublicEndpoint(HandlerMethod handlerMethod) {
        return AnnotatedElementUtils.hasAnnotation(handlerMethod.getMethod(), PublicEndpoint.class)
                || AnnotatedElementUtils.hasAnnotation(
                        handlerMethod.getBeanType(), PublicEndpoint.class);
    }
}
