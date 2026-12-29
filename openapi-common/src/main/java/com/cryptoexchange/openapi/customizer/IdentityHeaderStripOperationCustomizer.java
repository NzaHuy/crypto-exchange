package com.cryptoexchange.openapi.customizer;

import com.cryptoexchange.common.constant.HeaderConstants;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.parameters.Parameter;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.web.method.HandlerMethod;

/**
 * Defensively removes internal Gateway identity headers ({@code X-User-Id}, {@code X-User-Role})
 * from documented OpenAPI operations so callers never see headers stripped and overwritten by the
 * Perimeter Gatekeeper.
 */
public class IdentityHeaderStripOperationCustomizer implements OperationCustomizer {

    private static final Set<String> FORBIDDEN_HEADERS =
            Set.of(
                    HeaderConstants.X_USER_ID.toLowerCase(Locale.ROOT),
                    HeaderConstants.X_USER_ROLE.toLowerCase(Locale.ROOT));

    @Override
    public Operation customize(Operation operation, HandlerMethod handlerMethod) {
        List<Parameter> parameters = operation.getParameters();
        if (parameters == null || parameters.isEmpty()) {
            return operation;
        }
        parameters.removeIf(IdentityHeaderStripOperationCustomizer::isForbiddenIdentityHeader);
        if (parameters.isEmpty()) {
            operation.setParameters(null);
        }
        return operation;
    }

    private static boolean isForbiddenIdentityHeader(Parameter parameter) {
        if (parameter == null || !"header".equalsIgnoreCase(parameter.getIn())) {
            return false;
        }
        String name = parameter.getName();
        return name != null && FORBIDDEN_HEADERS.contains(name.toLowerCase(Locale.ROOT));
    }
}
