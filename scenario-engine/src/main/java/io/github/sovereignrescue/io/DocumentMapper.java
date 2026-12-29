package io.github.sovereignrescue.io;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import java.io.IOException;
import java.nio.file.Path;

public final class DocumentMapper {
    private final ObjectMapper json;
    private final ObjectMapper yaml;

    public DocumentMapper() {
        json = configured(new ObjectMapper());
        yaml = configured(new ObjectMapper(new YAMLFactory()));
    }

    private static ObjectMapper configured(ObjectMapper mapper) {
        return mapper.registerModule(new JavaTimeModule())
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .enable(SerializationFeature.INDENT_OUTPUT);
    }

    public <T> T read(Path path, Class<T> type) throws IOException {
        String name = path.getFileName().toString().toLowerCase();
        return (name.endsWith(".yaml") || name.endsWith(".yml") ? yaml : json).readValue(path.toFile(), type);
    }

    public void writeJson(Path path, Object value) throws IOException {
        json.writeValue(path.toFile(), value);
    }

    public String toJson(Object value) throws IOException {
        return json.writeValueAsString(value);
    }
}
