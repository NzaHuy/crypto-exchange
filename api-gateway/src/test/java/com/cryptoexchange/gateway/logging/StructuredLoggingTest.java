package com.cryptoexchange.gateway.logging;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.LoggingEvent;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import net.logstash.logback.composite.JsonProvider;
import net.logstash.logback.composite.loggingevent.LogLevelJsonProvider;
import net.logstash.logback.composite.loggingevent.MessageJsonProvider;
import net.logstash.logback.encoder.LoggingEventCompositeJsonEncoder;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

class StructuredLoggingTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    @DisplayName("JSON console encoder should serialize special characters into valid JSON")
    void shouldSerializeSpecialCharactersIntoValidJson() throws IOException {
        LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
        Logger logger = context.getLogger("com.cryptoexchange.test.JsonLogger");

        net.logstash.logback.composite.loggingevent.LoggingEventPatternJsonProvider
                patternProvider =
                        new net.logstash.logback.composite.loggingevent
                                .LoggingEventPatternJsonProvider();
        patternProvider.setPattern(
                "{\"service\":\"api-gateway\",\"traceId\":\"%X{traceId:-}\",\"spanId\":\"%X{spanId:-}\"}");

        LoggingEventCompositeJsonEncoder encoder = buildJsonEncoder(context, patternProvider);
        ByteArrayOutputStream outputStream = new ByteArrayOutputStream();

        String rawMessage =
                "Testing JSON escaping: \"quoted string\", newlines \n\r, tabs \t, and slashes \\ /";
        MDC.put("traceId", "4bf92f3577b34da6a3ce929d0e0e4736");
        MDC.put("spanId", "00f067aa0ba902b7");

        try {
            LoggingEvent event =
                    new LoggingEvent(
                            "com.cryptoexchange.test.JsonLogger",
                            logger,
                            Level.INFO,
                            rawMessage,
                            null,
                            null);

            byte[] encoded = encoder.encode(event);
            outputStream.write(encoded);

            String jsonOutput = outputStream.toString(StandardCharsets.UTF_8).trim();
            assertThat(jsonOutput).isNotEmpty();

            // Verify parseable by Jackson
            JsonNode rootNode = objectMapper.readTree(jsonOutput);
            assertThat(rootNode).isNotNull();
            assertThat(rootNode.has("message")).isTrue();
            assertThat(rootNode.get("message").asText()).isEqualTo(rawMessage);
            assertThat(rootNode.get("level").asText()).isEqualTo("INFO");
        } finally {
            MDC.clear();
            encoder.stop();
        }
    }

    @Test
    @DisplayName("Structured logging with exception should format valid stacktrace JSON")
    void shouldFormatValidStackTraceJson() throws IOException {
        LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
        Logger logger = context.getLogger("com.cryptoexchange.test.ExceptionLogger");

        net.logstash.logback.composite.loggingevent.StackTraceJsonProvider stackTraceProvider =
                new net.logstash.logback.composite.loggingevent.StackTraceJsonProvider();
        LoggingEventCompositeJsonEncoder encoder = buildJsonEncoder(context, stackTraceProvider);
        ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
        RuntimeException testException = new RuntimeException("Simulated failure with \"quotes\"");

        try {
            ILoggingEvent event =
                    new LoggingEvent(
                            "com.cryptoexchange.test.ExceptionLogger",
                            logger,
                            Level.ERROR,
                            "Operation failed",
                            testException,
                            null);

            byte[] encoded = encoder.encode(event);
            outputStream.write(encoded);

            String jsonOutput = outputStream.toString(StandardCharsets.UTF_8).trim();
            JsonNode rootNode = objectMapper.readTree(jsonOutput);

            assertThat(rootNode.get("level").asText()).isEqualTo("ERROR");
            assertThat(rootNode.get("message").asText()).isEqualTo("Operation failed");
            assertThat(rootNode.has("stack_trace")).isTrue();
        } finally {
            encoder.stop();
        }
    }

    @SafeVarargs
    private LoggingEventCompositeJsonEncoder buildJsonEncoder(
            LoggerContext context, JsonProvider<ILoggingEvent>... additionalProviders) {
        LoggingEventCompositeJsonEncoder encoder = new LoggingEventCompositeJsonEncoder();
        encoder.setContext(context);

        LogLevelJsonProvider levelProvider = new LogLevelJsonProvider();
        levelProvider.setFieldName("level");
        encoder.getProviders().addProvider(levelProvider);

        MessageJsonProvider messageProvider = new MessageJsonProvider();
        messageProvider.setFieldName("message");
        encoder.getProviders().addProvider(messageProvider);

        for (JsonProvider<ILoggingEvent> provider : additionalProviders) {
            encoder.getProviders().addProvider(provider);
        }

        encoder.start();
        return encoder;
    }
}
