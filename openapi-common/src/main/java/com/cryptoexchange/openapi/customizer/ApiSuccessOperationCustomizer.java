package com.cryptoexchange.openapi.customizer;

import com.cryptoexchange.openapi.annotation.ApiSuccess;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.HttpStatus;
import org.springframework.web.method.HandlerMethod;

/**
 * Translates repeatable method-level {@link ApiSuccess} annotations into OpenAPI {@code 2xx}
 * responses by cloning the content schema inferred by Springdoc for the handler's default {@code
 * 2xx} response.
 */
public class ApiSuccessOperationCustomizer implements OperationCustomizer {

    @Override
    public Operation customize(Operation operation, HandlerMethod handlerMethod) {
        List<ApiSuccess> annotations =
                new ArrayList<>(
                        AnnotatedElementUtils.getMergedRepeatableAnnotations(
                                handlerMethod.getMethod(), ApiSuccess.class));
        if (annotations.isEmpty()) {
            return operation;
        }

        ApiResponses responses = operation.getResponses();
        if (responses == null) {
            responses = new ApiResponses();
            operation.setResponses(responses);
        }

        ApiResponse template = findTemplate2xxResponse(responses);
        for (ApiSuccess apiSuccess : annotations) {
            int status = apiSuccess.status();
            if (status < 200 || status >= 300) {
                throw new IllegalStateException(
                        "@ApiSuccess requires a 2xx HTTP status but declared " + status);
            }
            String description = resolveDescription(status, apiSuccess.description());
            ApiResponse response = cloneResponse(template, description);
            responses.addApiResponse(String.valueOf(status), response);
        }

        return operation;
    }

    private static ApiResponse findTemplate2xxResponse(ApiResponses responses) {
        ApiResponse okResponse = responses.get("200");
        if (okResponse != null) {
            return okResponse;
        }
        for (Map.Entry<String, ApiResponse> entry : responses.entrySet()) {
            String key = entry.getKey();
            if (key != null && key.length() == 3 && key.startsWith("2")) {
                return entry.getValue();
            }
        }
        return null;
    }

    private static String resolveDescription(int status, String rawDescription) {
        String trimmed = rawDescription.trim();
        if (!trimmed.isEmpty()) {
            return trimmed;
        }
        HttpStatus httpStatus = HttpStatus.resolve(status);
        return httpStatus != null ? httpStatus.getReasonPhrase() : "HTTP " + status;
    }

    private static ApiResponse cloneResponse(ApiResponse template, String description) {
        ApiResponse response = new ApiResponse().description(description);
        if (template != null && template.getContent() != null) {
            Content clonedContent = new Content();
            clonedContent.putAll(template.getContent());
            response.setContent(clonedContent);
        }
        if (template != null && template.getHeaders() != null) {
            response.setHeaders(new LinkedHashMap<>(template.getHeaders()));
        }
        return response;
    }
}
