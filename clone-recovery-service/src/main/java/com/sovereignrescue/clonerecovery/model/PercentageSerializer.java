package com.sovereignrescue.clonerecovery.model;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.SerializerProvider;

import java.io.IOException;

/**
 * Renders a domain score that is always internally represented as a 0.0-1.0 fraction (so
 * threshold comparisons in {@code EvaluationService}/{@code SimilarityService} and existing
 * tests keep working unchanged) as a human-readable percentage string in JSON, e.g. {@code 0.9}
 * becomes {@code "90.0%"}. Applied only at the API/report serialization boundary via
 * {@code @JsonSerialize} on the relevant record components -- it never changes what any Java
 * caller of these records sees when reading the field directly.
 */
public class PercentageSerializer extends JsonSerializer<Double> {

    @Override
    public void serialize(Double value, JsonGenerator gen, SerializerProvider serializers) throws IOException {
        if (value == null) {
            gen.writeNull();
            return;
        }
        gen.writeString(String.format("%.1f%%", value * 100));
    }
}
