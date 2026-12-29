package com.cryptoexchange.openapi.customizer;

import io.swagger.v3.oas.annotations.media.Schema;
import java.lang.annotation.Annotation;

final class SchemaAnnotationOverrides {

    private SchemaAnnotationOverrides() {}

    static Overrides extract(Annotation[] annotations) {
        if (annotations == null) {
            return Overrides.EMPTY;
        }
        for (Annotation annotation : annotations) {
            if (annotation instanceof Schema schema) {
                return new Overrides(
                        schema.title().isEmpty() ? null : schema.title(),
                        schema.description().isEmpty() ? null : schema.description(),
                        schema.example().isEmpty() ? null : schema.example(),
                        schema.nullable() ? Boolean.TRUE : null,
                        schema.deprecated() ? Boolean.TRUE : null,
                        schema.pattern().isEmpty() ? null : schema.pattern(),
                        schema.defaultValue().isEmpty() ? null : schema.defaultValue());
            }
        }
        return Overrides.EMPTY;
    }

    record Overrides(
            String title,
            String description,
            String example,
            Boolean nullable,
            Boolean deprecated,
            String pattern,
            String defaultValue) {

        static final Overrides EMPTY = new Overrides(null, null, null, null, null, null, null);
    }
}
