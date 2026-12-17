package com.cryptoexchange.trading.controller;

import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.trading.exception.GlobalExceptionHandler;
import com.cryptoexchange.trading.repository.TradeRepository;
import com.cryptoexchange.trading.service.TradeQueryService;
import io.micrometer.tracing.Tracer;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class TradeControllerTest {

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        var queryService = new TradeQueryService(mock(TradeRepository.class));
        var tracerProvider = new StaticListableBeanFactory().getBeanProvider(Tracer.class);
        mvc =
                MockMvcBuilders.standaloneSetup(new TradeController(queryService))
                        .setControllerAdvice(new GlobalExceptionHandler(tracerProvider))
                        .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                        .build();
        SecurityContextHolder.getContext()
                .setAuthentication(
                        UsernamePasswordAuthenticationToken.authenticated(
                                UUID.randomUUID(), null, List.of()));
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void returnsPaginationMetadataForAnEmptyHistory() throws Exception {
        mvc.perform(get("/trades"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isEmpty())
                .andExpect(jsonPath("$.pagination.nextCursor").value(nullValue()))
                .andExpect(jsonPath("$.pagination.hasMore").value(false));
    }

    @ParameterizedTest
    @ValueSource(strings = {"symbol", "cursor", "limit"})
    void rejectsRepeatedParameters(String name) throws Exception {
        mvc.perform(get("/trades").queryParam(name, "first", "second"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
    }

    @Test
    void reportsMalformedCursorInTheExistingErrorEnvelope() throws Exception {
        mvc.perform(get("/trades").queryParam("cursor", "!"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.message").value("Invalid pagination cursor"))
                .andExpect(jsonPath("$.path").value("/trades"));
    }
}
