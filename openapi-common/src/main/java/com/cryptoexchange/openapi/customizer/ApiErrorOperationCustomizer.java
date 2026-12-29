package com.cryptoexchange.openapi.customizer;

import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.openapi.annotation.ApiError;
import io.swagger.v3.oas.models.Operation;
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
 * Translates repeatable class- and method-level {@link ApiError} annotations into OpenAPI error
 * responses referencing {@code #/components/schemas/ApiErrorResponse}, validating {@link ErrorCode}
 * HTTP status consistency and merging multiple declarations that share an HTTP status.
 */
public class ApiErrorOperationCustomizer implements OperationCustomizer {

    public static final String EXTENSION_ERROR_CODES = "x-error-codes";

    @Override
    public Operation customize(Operation operation, HandlerMethod handlerMethod) {
        List<ApiError> annotations = collectAnnotations(handlerMethod);
        if (annotations.isEmpty()) {
            return operation;
        }

        Map<Integer, List<ApiError>> byStatus = new LinkedHashMap<>();
        for (ApiError apiError : annotations) {
            validateErrorCodes(apiError);
            byStatus.computeIfAbsent(apiError.status(), k -> new ArrayList<>()).add(apiError);
        }

        ApiResponses responses = operation.getResponses();
        if (responses == null) {
            responses = new ApiResponses();
            operation.setResponses(responses);
        }

        for (Map.Entry<Integer, List<ApiError>> entry : byStatus.entrySet()) {
            int status = entry.getKey();
            List<ApiError> group = entry.getValue();
            ApiResponse response = buildMergedResponse(status, group);
            responses.addApiResponse(String.valueOf(status), response);
        }

        return operation;
    }

    private static List<ApiError> collectAnnotations(HandlerMethod handlerMethod) {
        List<ApiError> result = new ArrayList<>();
        result.addAll(
                AnnotatedElementUtils.getMergedRepeatableAnnotations(
                        handlerMethod.getBeanType(), ApiError.class));
        result.addAll(
                AnnotatedElementUtils.getMergedRepeatableAnnotations(
                        handlerMethod.getMethod(), ApiError.class));
        return result;
    }

    private static void validateErrorCodes(ApiError apiError) {
        for (ErrorCode code : apiError.codes()) {
            if (code.getHttpStatus() != apiError.status()) {
                throw new IllegalStateException(
                        "ErrorCode "
                                + code.name()
                                + " has HTTP status "
                                + code.getHttpStatus()
                                + " but @ApiError declared status "
                                + apiError.status());
            }
        }
    }

    private static ApiResponse buildMergedResponse(int status, List<ApiError> group) {
        Map<String, String> codeDetails = new LinkedHashMap<>();
        List<String> freeformLines = new ArrayList<>();

        for (ApiError apiError : group) {
            String description = apiError.description().trim();
            ErrorCode[] codes = apiError.codes();
            if (codes.length == 0) {
                if (!description.isEmpty() && !freeformLines.contains(description)) {
                    freeformLines.add(description);
                }
            } else {
                for (ErrorCode code : codes) {
                    String detail = description.isEmpty() ? code.getDefaultMessage() : description;
                    codeDetails.put(code.name(), detail);
                }
            }
        }

        List<String> lines = new ArrayList<>(freeformLines);
        for (Map.Entry<String, String> entry : codeDetails.entrySet()) {
            lines.add("- `" + entry.getKey() + "`: " + entry.getValue());
        }

        String mergedDescription;
        if (lines.isEmpty()) {
            HttpStatus httpStatus = HttpStatus.resolve(status);
            mergedDescription =
                    httpStatus != null ? httpStatus.getReasonPhrase() : "HTTP " + status;
        } else {
            mergedDescription = String.join("\n", lines);
        }

        ApiResponse response =
                SharedComponentsOpenApiCustomizer.jsonErrorResponse(mergedDescription);
        if (!codeDetails.isEmpty()) {
            response.addExtension(EXTENSION_ERROR_CODES, new ArrayList<>(codeDetails.keySet()));
        }
        return response;
    }
}
