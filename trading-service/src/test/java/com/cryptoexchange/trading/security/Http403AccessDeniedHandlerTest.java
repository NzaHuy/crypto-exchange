package com.cryptoexchange.trading.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.response.ApiErrorResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.tracing.Tracer;
import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;

class Http403AccessDeniedHandlerTest {

    @SuppressWarnings("unchecked")
    @Test
    void writesForbiddenApiErrorResponseWithSanitizedTraceId() throws IOException {
        ObjectMapper mapper = new ObjectMapper();
        ObjectProvider<Tracer> tracerProvider = mock(ObjectProvider.class);
        when(tracerProvider.getIfAvailable()).thenReturn(null);
        Http403AccessDeniedHandler handler = new Http403AccessDeniedHandler(mapper, tracerProvider);

        MockHttpServletRequest request = new MockHttpServletRequest("DELETE", "/orders/1");
        request.addHeader(HeaderConstants.X_TRACE_ID, "trace-403-trading");
        MockHttpServletResponse response = new MockHttpServletResponse();

        handler.handle(request, response, new AccessDeniedException("denied"));

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentType()).contains("application/json");
        ApiErrorResponse body =
                mapper.readValue(response.getContentAsString(), ApiErrorResponse.class);
        assertThat(body.status()).isEqualTo(403);
        assertThat(body.code()).isEqualTo(ErrorCode.FORBIDDEN.name());
        assertThat(body.message()).isEqualTo(ErrorCode.FORBIDDEN.getDefaultMessage());
        assertThat(body.path()).isEqualTo("/orders/1");
        assertThat(body.traceId()).isEqualTo("trace-403-trading");
    }
}
