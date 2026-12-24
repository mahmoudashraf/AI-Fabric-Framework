package com.ai.fabric.runtime.worker;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;

final class WorkerJson {
    private WorkerJson() { }

    // Strictness belongs to worker input, not to other users of the application mapper.
    static ObjectReader input(ObjectMapper mapper) {
        return mapper.reader().with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }
}
