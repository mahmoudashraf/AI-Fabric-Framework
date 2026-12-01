package com.ai.fabric.runtime.web;

import com.ai.fabric.runtime.auth.RuntimeRequestAuthResolver;
import com.ai.fabric.runtime.auth.RuntimeResolvedIdentity;
import com.ai.fabric.runtime.documents.DocumentUploadService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/documents/uploads")
@ConditionalOnProperty(prefix = "loomai.documents", name = "enabled", havingValue = "true")
public class DocumentUploadController {
    private final RuntimeRequestAuthResolver auth;
    private final DocumentUploadService uploads;
    public DocumentUploadController(RuntimeRequestAuthResolver auth, DocumentUploadService uploads) {
        this.auth = auth; this.uploads = uploads;
    }
    @GetMapping
    public DocumentUploadService.Status status(HttpServletRequest request) {
        return uploads.status(authorize(request, "documents:read"));
    }
    @PostMapping
    public DocumentUploadService.Receipt upload(@RequestBody DocumentUploadService.Request body,
        @RequestHeader("Idempotency-Key") String key, HttpServletRequest request) {
        return uploads.upload(authorize(request, "documents:upload"), body, key);
    }
    private RuntimeResolvedIdentity authorize(HttpServletRequest request, String scope) {
        var identity = auth.resolveVerifiedPrivateContext(request, "document upload");
        auth.requireScope(identity, scope, "document upload"); return identity;
    }
}
