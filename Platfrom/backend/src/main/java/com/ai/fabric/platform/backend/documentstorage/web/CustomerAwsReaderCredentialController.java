package com.ai.fabric.platform.backend.documentstorage.web;

import com.ai.fabric.platform.backend.documentstorage.service.CustomerAwsReaderCredentialService;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/document-storage/runtime/readers")
public class CustomerAwsReaderCredentialController {
    private final CustomerAwsReaderCredentialService readers;
    public CustomerAwsReaderCredentialController(CustomerAwsReaderCredentialService readers){this.readers=readers;}
    @PostMapping("/{deploymentId}/{targetId}")
    public ResponseEntity<CustomerAwsReaderCredentialService.ReaderCredentials> credentials(@PathVariable String deploymentId,@PathVariable String targetId,
        @RequestHeader(name="X-LoomAI-Document-Reader",required=false) String token) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("Pragma","no-cache").body(readers.credentials(deploymentId,targetId,token));
    }
}
