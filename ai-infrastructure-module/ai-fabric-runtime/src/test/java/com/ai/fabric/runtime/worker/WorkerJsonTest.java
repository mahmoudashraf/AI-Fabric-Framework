package com.ai.fabric.runtime.worker;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkerJsonTest {
    @Test
    void rejectsAmbiguousBytesWithoutChangingTheSharedParser() throws Exception {
        var mapper = new ObjectMapper();
        var input = WorkerJson.input(mapper);
        var duplicate = "{\"data\":{\"id\":1,\"id\":2}}".getBytes(StandardCharsets.UTF_8);
        var extra = "{} {}".getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> input.readTree(duplicate)).isInstanceOf(JsonProcessingException.class);
        assertThatThrownBy(() -> input.readTree(extra)).isInstanceOf(JsonProcessingException.class);
        assertThat(input.readTree("{}".getBytes(StandardCharsets.UTF_8)).isObject()).isTrue();
        assertThat(mapper.readTree(duplicate).at("/data/id").asInt()).isEqualTo(2);
        assertThat(mapper.readTree(extra).isObject()).isTrue();
    }
}
