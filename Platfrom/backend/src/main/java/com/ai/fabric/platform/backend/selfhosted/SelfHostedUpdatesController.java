package com.ai.fabric.platform.backend.selfhosted;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Map;

/** Only the installer writes the report. This endpoint has no Docker or release management credentials. */
@RestController
@ConditionalOnProperty(prefix = "platform.installation", name = "mode", havingValue = "SELF_HOSTED")
@PreAuthorize("hasRole('PLATFORM_ADMIN')")
public class SelfHostedUpdatesController {
    private final ObjectMapper mapper;

    public SelfHostedUpdatesController(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    public record Report(String installationId, String current, String candidate, String previous,
                         String checkedAt, String operation, Map<String,String> installedImages,
                         Map<String,String> candidateImages) {}

    @GetMapping("/api/self-hosted/updates")
    public ResponseEntity<Report> updates() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(
            read(Path.of("/run/loomai-release/status.json"), System.getenv("PLATFORM_INSTALLATION_ID")));
    }

    Report read(Path file, String installationId) {
        try {
            if (installationId != null && !installationId.isBlank()
                    && Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) && Files.size(file) < 16384) {
                Report report = mapper.readValue(file.toFile(), Report.class);
                if (installationId.equals(report.installationId()) && report.current() != null
                        && report.installedImages() != null) return report;
            }
        } catch (IOException ignored) {
            // Never return the host path, raw input or any parsing diagnostics.
        }
        throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "No verified installation report available");
    }
}
