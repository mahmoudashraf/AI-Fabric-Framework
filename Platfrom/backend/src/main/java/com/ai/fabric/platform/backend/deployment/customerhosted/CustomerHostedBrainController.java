package com.ai.fabric.platform.backend.deployment.customerhosted;

import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import static com.ai.fabric.platform.backend.deployment.customerhosted.CustomerHostedContracts.*;

@RestController
@RequestMapping("/api/deployments/{brainId}/customer-hosted")
@PreAuthorize("hasAnyRole('PLATFORM_ADMIN','PLATFORM_OPERATOR','CUSTOMER_ADMIN')")
public class CustomerHostedBrainController {
    private final CustomerHostedBrainService service;
    public CustomerHostedBrainController(CustomerHostedBrainService service) { this.service=service; }
    @PostMapping("/preview") public Preview preview(@PathVariable String brainId, @Valid @RequestBody Selection selection) { return service.preview(brainId, selection); }
    @PostMapping("/targets") public TargetSummary register(@PathVariable String brainId, @Valid @RequestBody Registration request) { return service.register(brainId, request); }
    @GetMapping("/targets") public List<TargetSummary> list(@PathVariable String brainId) { return service.list(brainId); }
    @GetMapping("/targets/{targetId}") public TargetSummary get(@PathVariable String brainId, @PathVariable String targetId) { return service.get(brainId, targetId); }
    @PostMapping("/targets/{targetId}/verify") public TargetSummary verify(@PathVariable String brainId, @PathVariable String targetId) { return service.verify(brainId, targetId); }
    @GetMapping("/targets/{targetId}/bundle") public ResponseEntity<byte[]> bundle(@PathVariable String brainId, @PathVariable String targetId) {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/zip")).cacheControl(CacheControl.noStore())
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=smart-brain-compose.zip").body(service.bundle(brainId, targetId));
    }
    @PostMapping("/targets/{targetId}/credentials") public ResponseEntity<String> credentials(@PathVariable String brainId,
            @PathVariable String targetId, @Valid @RequestBody Confirmation confirmation) {
        return ResponseEntity.ok().contentType(MediaType.TEXT_PLAIN).cacheControl(CacheControl.noStore())
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=runtime-credentials.env")
            .body(service.credentials(brainId, targetId, confirmation));
    }
}
