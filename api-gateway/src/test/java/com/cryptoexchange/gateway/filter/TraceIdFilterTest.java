package com.cryptoexchange.gateway.filter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.cryptoexchange.common.constant.HeaderConstants;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.core.Ordered;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

class TraceIdFilterTest {

    private TraceIdFilter filter;
    private WebFilterChain chain;

    @BeforeEach
    void setUp() {
        filter = new TraceIdFilter();
        chain = mock(WebFilterChain.class);
        when(chain.filter(any())).thenReturn(Mono.empty());
    }

    @Test
    @DisplayName("Should have HIGHEST_PRECEDENCE order")
    void shouldHaveHighestPrecedence() {
        assertThat(filter.getOrder()).isEqualTo(Ordered.HIGHEST_PRECEDENCE);
    }

    @Test
    @DisplayName("Should preserve and propagate existing valid X-Trace-Id")
    void shouldPreserveExistingTraceId() {
        String existingTraceId = "custom-trace-id-12345";
        MockServerWebExchange exchange =
                MockServerWebExchange.from(
                        MockServerHttpRequest.get("/api/v1/market/ticker")
                                .header(HeaderConstants.X_TRACE_ID, existingTraceId)
                                .build());

        filter.filter(exchange, chain).block();

        ArgumentCaptor<ServerWebExchange> captor = ArgumentCaptor.forClass(ServerWebExchange.class);
        verify(chain).filter(captor.capture());

        ServerWebExchange captured = captor.getValue();
        assertThat(captured.getRequest().getHeaders().getFirst(HeaderConstants.X_TRACE_ID))
                .isEqualTo(existingTraceId);
        assertThat(exchange.getResponse().getHeaders().getFirst(HeaderConstants.X_TRACE_ID))
                .isEqualTo(existingTraceId);
    }

    @Test
    @DisplayName("Should generate new UUID X-Trace-Id when missing from client")
    void shouldGenerateTraceIdWhenMissing() {
        MockServerWebExchange exchange =
                MockServerWebExchange.from(
                        MockServerHttpRequest.get("/api/v1/market/ticker").build());

        filter.filter(exchange, chain).block();

        ArgumentCaptor<ServerWebExchange> captor = ArgumentCaptor.forClass(ServerWebExchange.class);
        verify(chain).filter(captor.capture());

        ServerWebExchange captured = captor.getValue();
        String generatedRequestId =
                captured.getRequest().getHeaders().getFirst(HeaderConstants.X_TRACE_ID);
        assertThat(generatedRequestId).isNotBlank();
        assertThat(UUID.fromString(generatedRequestId)).isNotNull();

        String responseTraceId =
                exchange.getResponse().getHeaders().getFirst(HeaderConstants.X_TRACE_ID);
        assertThat(responseTraceId).isEqualTo(generatedRequestId);
    }

    @Test
    @DisplayName("Should replace invalid X-Trace-Id with newly generated UUID")
    void shouldReplaceInvalidTraceId() {
        MockServerWebExchange exchange =
                MockServerWebExchange.from(
                        MockServerHttpRequest.get("/api/v1/market/ticker")
                                .header(HeaderConstants.X_TRACE_ID, "inv@lid trace id!!!")
                                .build());

        filter.filter(exchange, chain).block();

        ArgumentCaptor<ServerWebExchange> captor = ArgumentCaptor.forClass(ServerWebExchange.class);
        verify(chain).filter(captor.capture());

        ServerWebExchange captured = captor.getValue();
        String generatedRequestId =
                captured.getRequest().getHeaders().getFirst(HeaderConstants.X_TRACE_ID);
        assertThat(generatedRequestId).isNotEqualTo("inv@lid trace id!!!");
        assertThat(UUID.fromString(generatedRequestId)).isNotNull();
    }
}
