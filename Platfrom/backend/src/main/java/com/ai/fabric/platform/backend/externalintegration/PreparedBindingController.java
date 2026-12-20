package com.ai.fabric.platform.backend.externalintegration;

import com.ai.fabric.platform.backend.customerselfservice.service.CustomerOfferEntitlementService;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;

import static com.ai.fabric.platform.backend.externalintegration.ExternalIntegrationContracts.*;
import static org.springframework.http.HttpStatus.NOT_FOUND;

/** No credentials in the browser. An operator-prepared pair still requires two normal owner binds. */
@RestController
@ConditionalOnProperty(name = "platform.recovery.prepared-bindings-sha256")
@RequestMapping("/api/customer-self-service/catalogue/{offer}/deployments/{brain}/external-integrations")
public class PreparedBindingController {
    record Pair(String customer, String owner, String offer, String brain, long issued, long until,
                List<BindRequest> requests) {
        @Override public String toString() { return "Prepared binding pair [redacted]"; }
    }
    record Selection(String approvalId, String targetProfileId, String versionId, String bindingSlotId) {}

    private final ExternalIntegrationService service;
    private final CustomerOfferEntitlementService accounts;
    private final ReviewedProductionTransfer transfer;
    private final ObjectMapper mapper;
    private final String digest;
    private static final Path FILE = Path.of("/dev/shm/loomai-reviewed-bindings.json");

    public PreparedBindingController(ExternalIntegrationService service, CustomerOfferEntitlementService accounts,
            ReviewedProductionTransfer transfer, ObjectMapper mapper,
            @Value("${platform.recovery.prepared-bindings-sha256}") String digest) {
        this.service = service;
        this.accounts = accounts;
        this.transfer = transfer;
        this.mapper = mapper;
        this.digest = digest;
    }

    @PreAuthorize("hasRole('CUSTOMER_ADMIN')")
    @PostMapping(value = "/bind-prepared", consumes = "application/json")
    public Summary confirm(@PathVariable String offer, @PathVariable String brain, @RequestBody Selection selection) {
        var actor = accounts.requireCustomerActor();
        var pair = read(FILE, Instant.now().getEpochSecond());
        if (!actor.customerId().equals(pair.customer()) || !actor.userId().equals(pair.owner())
                || !offer.equals(pair.offer()) || !brain.equals(pair.brain())
                || !transfer.applies(brain, selection.targetProfileId())) throw unavailable();
        var selected = pair.requests().stream().filter(r -> new Selection(r.approvalId(), r.targetProfileId(),
            r.versionId(), r.bindingSlotId()).equals(selection)).toList();
        if (selected.size() != 1) throw unavailable();
        // The transactional bind verifies active ownership, the signed source, current
        // placement window, operation, credential schema, approval and idempotency.
        return service.bind(offer, brain, selected.getFirst());
    }

    Pair read(Path path, long now) {
        try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            var bytes = input.readNBytes(32769);
            if (bytes.length > 32768 || !digest.equals(HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(bytes)))) throw unavailable();
            Pair pair = mapper.readerFor(Pair.class).with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .readValue(bytes);
            if (pair.issued() <= 0 || pair.issued() > now || pair.until() <= now || pair.until() - pair.issued() > 3600
                    || pair.requests().size() != 2 || pair.requests().stream().map(BindRequest::bindingSlotId).distinct().count() != 2
                    || pair.requests().stream().map(BindRequest::approvalId).distinct().count() != 2
                    || pair.requests().stream().map(BindRequest::targetProfileId).distinct().count() != 1
                    || pair.requests().stream().map(BindRequest::versionId).distinct().count() != 1)
                throw unavailable();
            return pair;
        } catch (IOException | NoSuchAlgorithmException | RuntimeException ignored) {
            throw unavailable();
        }
    }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(NOT_FOUND, "PREPARED_BINDING_UNAVAILABLE");
    }
}
