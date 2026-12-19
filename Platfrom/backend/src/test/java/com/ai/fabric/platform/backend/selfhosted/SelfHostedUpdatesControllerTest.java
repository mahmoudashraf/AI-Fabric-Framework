package com.ai.fabric.platform.backend.selfhosted;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.server.ResponseStatusException;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class SelfHostedUpdatesControllerTest {
    @Test void onlyReadsOwnSmallRegularReport(@TempDir Path folder) throws Exception {
        var controller = new SelfHostedUpdatesController(new ObjectMapper());
        var file = folder.resolve("status.json");
        assertThrows(ResponseStatusException.class, () -> controller.read(file, "one"));
        Files.writeString(file, """
            {"installationId":"one","current":"1.0.0","installedImages":{"console":"sha256:abcd"}}
            """);
        assertEquals("1.0.0", controller.read(file, "one").current());
        assertThrows(ResponseStatusException.class, () -> controller.read(file, "two"));
        var link = Files.createSymbolicLink(folder.resolve("redirect"), file);
        assertThrows(ResponseStatusException.class, () -> controller.read(link, "one"));
        Files.writeString(file, "bad");
        assertThrows(ResponseStatusException.class, () -> controller.read(file, "one"));
    }
}
