package com.cryptoexchange.openapi.customizer;

import com.cryptoexchange.common.enums.CandleInterval;
import com.cryptoexchange.common.model.Asset;
import com.cryptoexchange.common.model.Symbol;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonValue;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JavaType;
import io.swagger.v3.core.converter.AnnotatedType;
import io.swagger.v3.core.converter.ModelConverter;
import io.swagger.v3.core.converter.ModelConverterContext;
import io.swagger.v3.core.util.Json;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;

/**
 * Maps {@link BigDecimal} properties annotated with {@code @JsonFormat(shape = STRING)} to OpenAPI
 * {@code type: string} (preserving fixed-point decimal precision) and resolves {@code common}
 * {@code @JsonValue} value objects ({@link Symbol}, {@link Asset}, {@link CandleInterval}) as clean
 * string schemas with canonical examples.
 */
public class FixedPointAndValueObjectModelConverter implements ModelConverter {

    @Override
    public Schema<?> resolve(
            AnnotatedType type, ModelConverterContext context, Iterator<ModelConverter> chain) {
        Class<?> rawClass = resolveRawClass(type);
        if (rawClass == BigDecimal.class && hasStringJsonFormat(type)) {
            Schema<?> resolved =
                    chain.hasNext() ? chain.next().resolve(type, context, chain) : null;
            StringSchema schema = new StringSchema();
            copyResolvedMetadata(resolved, schema);
            applyOverrides(schema, type.getCtxAnnotations());
            return schema;
        }
        if (rawClass == Symbol.class) {
            StringSchema schema = new StringSchema();
            schema.setDescription("Canonical trading pair symbol (BASE_QUOTE).");
            schema.setExample("BTC_USDT");
            applyOverrides(schema, type.getCtxAnnotations());
            return schema;
        }
        if (rawClass == Asset.class) {
            StringSchema schema = new StringSchema();
            schema.setDescription("Asset ticker code.");
            schema.setExample("BTC");
            applyOverrides(schema, type.getCtxAnnotations());
            return schema;
        }
        if (rawClass == CandleInterval.class) {
            StringSchema schema = new StringSchema();
            schema.setDescription("Candlestick aggregation interval.");
            schema.setEnum(
                    new ArrayList<>(
                            Arrays.stream(CandleInterval.values())
                                    .map(CandleInterval::getCode)
                                    .toList()));
            schema.setExample(CandleInterval.ONE_MINUTE.getCode());
            applyOverrides(schema, type.getCtxAnnotations());
            return schema;
        }
        Schema<?> resolved = chain.hasNext() ? chain.next().resolve(type, context, chain) : null;
        if (resolved != null && rawClass != null && hasJsonValueMethod(rawClass)) {
            applyJsonValueClassSchema(resolved, rawClass);
        }
        return resolved;
    }

    private static boolean hasJsonValueMethod(Class<?> rawClass) {
        for (Method method : rawClass.getMethods()) {
            JsonValue jsonValue = method.getAnnotation(JsonValue.class);
            if (jsonValue != null && jsonValue.value()) {
                return true;
            }
        }
        return false;
    }

    private static void applyJsonValueClassSchema(Schema<?> schema, Class<?> rawClass) {
        SchemaAnnotationOverrides.Overrides overrides =
                SchemaAnnotationOverrides.extract(rawClass.getAnnotations());
        if (overrides.title() != null && schema.getTitle() == null) {
            schema.setTitle(overrides.title());
        }
        if (overrides.description() != null && schema.getDescription() == null) {
            schema.setDescription(overrides.description());
        }
        if (overrides.example() != null && schema.getExample() == null) {
            schema.setExample(parseStructuredExample(schema, overrides.example()));
        }
    }

    private static Object parseStructuredExample(Schema<?> schema, String rawExample) {
        if ("array".equals(schema.getType()) || "object".equals(schema.getType())) {
            try {
                return Json.mapper().readValue(rawExample, Object.class);
            } catch (JsonProcessingException ignored) {
                return rawExample;
            }
        }
        return rawExample;
    }

    private static void copyResolvedMetadata(Schema<?> resolved, StringSchema target) {
        if (resolved == null) {
            return;
        }
        target.setTitle(resolved.getTitle());
        target.setDescription(resolved.getDescription());
        target.setNullable(resolved.getNullable());
        target.setDeprecated(resolved.getDeprecated());
        target.setReadOnly(resolved.getReadOnly());
        target.setWriteOnly(resolved.getWriteOnly());
        target.setPattern(resolved.getPattern());
        if (resolved.getDefault() != null) {
            target.setDefault(resolved.getDefault().toString());
        }
        if (resolved.getExample() != null) {
            target.setExample(resolved.getExample().toString());
        }
    }

    private static Class<?> resolveRawClass(AnnotatedType type) {
        if (type == null || type.getType() == null) {
            return null;
        }
        Type underlying = type.getType();
        if (underlying instanceof JavaType javaType) {
            return javaType.getRawClass();
        }
        if (underlying instanceof Class<?> clazz) {
            return clazz;
        }
        return Json.mapper().constructType(underlying).getRawClass();
    }

    private static boolean hasStringJsonFormat(AnnotatedType type) {
        Annotation[] annotations = type.getCtxAnnotations();
        if (annotations == null) {
            return false;
        }
        for (Annotation annotation : annotations) {
            if (annotation instanceof JsonFormat jsonFormat
                    && jsonFormat.shape() == JsonFormat.Shape.STRING) {
                return true;
            }
        }
        return false;
    }

    private static void applyOverrides(StringSchema schema, Annotation[] annotations) {
        SchemaAnnotationOverrides.Overrides overrides =
                SchemaAnnotationOverrides.extract(annotations);
        if (overrides.title() != null) {
            schema.setTitle(overrides.title());
        }
        if (overrides.description() != null) {
            schema.setDescription(overrides.description());
        }
        if (overrides.example() != null) {
            schema.setExample(overrides.example());
        }
        if (overrides.nullable() != null) {
            schema.setNullable(overrides.nullable());
        }
        if (overrides.deprecated() != null) {
            schema.setDeprecated(overrides.deprecated());
        }
        if (overrides.pattern() != null) {
            schema.setPattern(overrides.pattern());
        }
        if (overrides.defaultValue() != null) {
            schema.setDefault(overrides.defaultValue());
        }
    }
}
