package com.cryptoexchange.openapi.customizer;

import com.cryptoexchange.openapi.annotation.RateLimited;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.headers.Header;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.web.method.HandlerMethod;

/**
 * Processes {@link RateLimited} metadata on External operations, attaching {@code X-RateLimit-*}
 * header {@code $ref} entries to {@code 2xx} responses, {@code 429 Too Many Requests}, and (when
 * {@code failClosed = true}) {@code 503 Service Unavailable} without overwriting explicit
 * responses.
 */
public class RateLimitedOperationCustomizer implements OperationCustomizer {

    @Override
    public Operation customize(Operation operation, HandlerMethod handlerMethod) {
        RateLimited rateLimited = resolveAnnotation(handlerMethod);
        if (rateLimited == null || !rateLimited.enabled()) {
            return operation;
        }

        ApiResponses responses = operation.getResponses();
        if (responses == null) {
            responses = new ApiResponses();
            operation.setResponses(responses);
        }

        for (Map.Entry<String, ApiResponse> entry : responses.entrySet()) {
            if (is2xxStatus(entry.getKey())) {
                attachRateLimitHeaders(entry.getValue(), false);
            }
        }

        ApiResponse existing429 = responses.get("429");
        if (existing429 == null) {
            responses.addApiResponse(
                    "429",
                    new ApiResponse()
                            .$ref(SharedComponentsOpenApiCustomizer.REF_TOO_MANY_REQUESTS));
        } else if (existing429.get$ref() == null) {
            attachRateLimitHeaders(existing429, true);
        }

        if (rateLimited.failClosed()) {
            responses.putIfAbsent(
                    "503",
                    new ApiResponse()
                            .$ref(SharedComponentsOpenApiCustomizer.REF_SERVICE_UNAVAILABLE));
        }

        return operation;
    }

    private static RateLimited resolveAnnotation(HandlerMethod handlerMethod) {
        RateLimited methodAnnotation =
                AnnotatedElementUtils.findMergedAnnotation(
                        handlerMethod.getMethod(), RateLimited.class);
        if (methodAnnotation != null) {
            return methodAnnotation;
        }
        return AnnotatedElementUtils.findMergedAnnotation(
                handlerMethod.getBeanType(), RateLimited.class);
    }

    private static boolean is2xxStatus(String statusCode) {
        return statusCode != null && statusCode.length() == 3 && statusCode.startsWith("2");
    }

    private static void attachRateLimitHeaders(ApiResponse response, boolean includeRetryAfter) {
        if (response == null) {
            return;
        }
        Map<String, Header> headers = response.getHeaders();
        if (headers == null) {
            headers = new LinkedHashMap<>();
            response.setHeaders(headers);
        }
        headers.putIfAbsent(
                SharedComponentsOpenApiCustomizer.HEADER_RATE_LIMIT_LIMIT,
                new Header().$ref(SharedComponentsOpenApiCustomizer.REF_HEADER_RATE_LIMIT_LIMIT));
        headers.putIfAbsent(
                SharedComponentsOpenApiCustomizer.HEADER_RATE_LIMIT_REMAINING,
                new Header()
                        .$ref(SharedComponentsOpenApiCustomizer.REF_HEADER_RATE_LIMIT_REMAINING));
        headers.putIfAbsent(
                SharedComponentsOpenApiCustomizer.HEADER_RATE_LIMIT_RESET,
                new Header().$ref(SharedComponentsOpenApiCustomizer.REF_HEADER_RATE_LIMIT_RESET));
        if (includeRetryAfter) {
            headers.putIfAbsent(
                    SharedComponentsOpenApiCustomizer.HEADER_RETRY_AFTER,
                    new Header().$ref(SharedComponentsOpenApiCustomizer.REF_HEADER_RETRY_AFTER));
        }
    }
}
