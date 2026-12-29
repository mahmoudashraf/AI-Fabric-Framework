package com.ai.fabric.platform.backend.deployment.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class CoolifyApiClient {

    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(45);
    private static final int MAX_RETRY_ATTEMPTS = 8;
    private static final Duration RETRY_BASE_DELAY = Duration.ofSeconds(1);
    private static final Duration MAX_RETRY_DELAY = Duration.ofSeconds(30);

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public CoolifyApiClient(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(15))
            .build();
    }

    public JsonNode health(CoolifyConnection connection) {
        return requestJson(connection, "GET", "/health", null, true);
    }

    public String version(CoolifyConnection connection) {
        JsonNode response = requestJson(connection, "GET", "/version", null, true);
        if (response.isTextual()) {
            return response.asText();
        }
        String version = response.path("version").asText(null);
        return StringUtils.hasText(version) ? version : response.toString();
    }

    public JsonNode getServer(CoolifyConnection connection, String serverUuid) {
        return requestJson(
            connection,
            "GET",
            "/servers/" + encodePath(serverUuid),
            null,
            false
        );
    }

    public JsonNode getDestination(CoolifyConnection connection, String destinationUuid) {
        return requestJson(
            connection,
            "GET",
            "/destinations/" + encodePath(destinationUuid),
            null,
            false
        );
    }

    public Optional<CoolifyDestinationPlacement> resolveDestinationPlacement(CoolifyConnection connection,
                                                                              String serverUuid,
                                                                              String destinationUuid) {
        Optional<CoolifyDestinationPlacement> direct = destinationPlacement(
            getDestination(connection, destinationUuid),
            destinationUuid,
            "DESTINATION_ENDPOINT"
        );
        if (direct.isPresent()) {
            return direct;
        }

        JsonNode serverDestinations = requestJson(
            connection,
            "GET",
            "/servers/" + encodePath(serverUuid) + "/destinations",
            null,
            false
        );
        Optional<CoolifyDestinationPlacement> serverInventory = destinationPlacementFromArray(
            serverDestinations,
            destinationUuid,
            "SERVER_DESTINATION_INVENTORY"
        );
        if (serverInventory.isPresent()) {
            return serverInventory;
        }

        Optional<CoolifyDestinationPlacement> applicationInventory = destinationPlacementFromResources(
            requestJson(connection, "GET", "/applications", null, true),
            destinationUuid
        );
        if (applicationInventory.isPresent()) {
            return applicationInventory;
        }
        return destinationPlacementFromResources(
            requestJson(connection, "GET", "/databases", null, true),
            destinationUuid
        );
    }

    public List<CoolifyApplicationSummary> listApplications(CoolifyConnection connection) {
        JsonNode response = requestJson(connection, "GET", "/applications", null, true);
        List<CoolifyApplicationSummary> applications = new ArrayList<>();
        if (response.isArray()) {
            for (JsonNode item : response) {
                applications.add(toApplication(item));
            }
        }
        return applications;
    }

    public List<CoolifyDatabaseSummary> listDatabases(CoolifyConnection connection) {
        JsonNode response = requestJson(connection, "GET", "/databases", null, true);
        List<CoolifyDatabaseSummary> databases = new ArrayList<>();
        if (response.isArray()) {
            for (JsonNode item : response) {
                databases.add(toDatabase(item));
            }
        }
        return databases;
    }

    public List<CoolifyProjectSummary> listProjects(CoolifyConnection connection) {
        JsonNode response = requestJson(connection, "GET", "/projects", null, true);
        List<CoolifyProjectSummary> projects = new ArrayList<>();
        if (response.isArray()) {
            for (JsonNode item : response) {
                projects.add(toProject(item));
            }
        }
        return projects;
    }

    public String createProject(CoolifyConnection connection, String name, String description) {
        ObjectNode body = objectMapper.createObjectNode();
        put(body, "name", name);
        put(body, "description", description);
        JsonNode response = requestJson(connection, "POST", "/projects", body, true);
        String uuid = textFirst(response, "uuid");
        if (!StringUtils.hasText(uuid)) {
            throw new CoolifyApiException("Coolify project create did not return a project UUID.", 201, "/projects");
        }
        return uuid;
    }

    public List<CoolifyEnvironmentSummary> listEnvironments(CoolifyConnection connection, String projectUuid) {
        JsonNode response = requestJson(connection, "GET", "/projects/" + encodePath(projectUuid) + "/environments", null, true);
        List<CoolifyEnvironmentSummary> environments = new ArrayList<>();
        if (response.isArray()) {
            for (JsonNode item : response) {
                environments.add(toEnvironment(projectUuid, item));
            }
        }
        return environments;
    }

    public Optional<CoolifyEnvironmentSummary> getEnvironment(CoolifyConnection connection,
                                                              String projectUuid,
                                                              String environmentNameOrUuid) {
        JsonNode response = requestJson(
            connection,
            "GET",
            "/projects/" + encodePath(projectUuid) + "/" + encodePath(environmentNameOrUuid),
            null,
            false
        );
        if (response == null || response.isMissingNode() || response.isNull()) {
            return Optional.empty();
        }
        return Optional.of(toEnvironment(projectUuid, response));
    }

    public String createEnvironment(CoolifyConnection connection, String projectUuid, String name) {
        ObjectNode body = objectMapper.createObjectNode();
        put(body, "name", name);
        JsonNode response = requestJson(connection, "POST", "/projects/" + encodePath(projectUuid) + "/environments", body, true);
        String uuid = textFirst(response, "uuid");
        if (!StringUtils.hasText(uuid)) {
            throw new CoolifyApiException(
                "Coolify environment create did not return an environment UUID.",
                201,
                "/projects/" + encodePath(projectUuid) + "/environments"
            );
        }
        return uuid;
    }

    public Optional<CoolifyApplicationSummary> getApplication(CoolifyConnection connection, String uuid) {
        JsonNode response = requestJson(
            connection,
            "GET",
            "/applications/" + encodePath(uuid),
            null,
            false
        );
        if (response == null || response.isMissingNode() || response.isNull()) {
            return Optional.empty();
        }
        return Optional.of(toApplication(response));
    }

    public Optional<CoolifyDatabaseSummary> getDatabase(CoolifyConnection connection, String uuid) {
        JsonNode response = requestJson(
            connection,
            "GET",
            "/databases/" + encodePath(uuid),
            null,
            false
        );
        if (response == null || response.isMissingNode() || response.isNull()) {
            return Optional.empty();
        }
        return Optional.of(toDatabase(response));
    }

    public Optional<CoolifyDeploymentSummary> getDeployment(CoolifyConnection connection, String deploymentUuid) {
        JsonNode response = requestJson(
            connection,
            "GET",
            "/deployments/" + encodePath(deploymentUuid),
            null,
            false
        );
        if (response == null || response.isMissingNode() || response.isNull()) {
            return Optional.empty();
        }
        return Optional.of(toDeployment(response));
    }

    JsonNode transferCreationAudit(CoolifyConnection connection) {
        return requestJson(connection, "GET", "/audit-events?per_page=100", null, true);
    }

    boolean hasNoApplicationSettings(CoolifyConnection connection, String uuid) {
        return environmentInventory(connection,uuid).isEmpty();
    }

    /** A bounded complete history is required; a truncated page cannot prove that no job is pending. */
    public List<CoolifyDeploymentSummary> applicationDeploymentHistory(CoolifyConnection connection, String applicationUuid) {
        JsonNode response = requestJson(connection, "GET",
            "/deployments/applications/" + encodePath(applicationUuid) + "?skip=0&take=100", null, false);
        if (response == null || !response.path("count").isIntegralNumber()
            || !response.path("count").canConvertToInt() || !response.path("deployments").isArray()
            || response.path("count").asInt() != response.path("deployments").size()
            || response.path("deployments").size() > 100) {
            throw new IllegalStateException("COOLIFY_COMPLETE_DEPLOYMENT_HISTORY_REQUIRED");
        }
        var deployments = new ArrayList<CoolifyDeploymentSummary>();
        for (JsonNode item : response.path("deployments")) deployments.add(toDeployment(item));
        return List.copyOf(deployments);
    }

    public String createDockerImageApplication(CoolifyConnection connection,
                                               CoolifyCreateDockerImageApplicationRequest request) {
        ObjectNode body = dockerImageApplicationBody(request);
        JsonNode response = requestJson(connection, "POST", "/applications/dockerimage", body, true);
        String uuid = response.path("uuid").asText(null);
        if (!StringUtils.hasText(uuid)) {
            throw new CoolifyApiException("Coolify application create did not return an application UUID.", 201, "/applications/dockerimage");
        }
        return uuid;
    }

    public String createPublicApplication(CoolifyConnection connection,
                                          CoolifyCreatePublicApplicationRequest request) {
        ObjectNode body = publicApplicationBody(request);
        JsonNode response = requestJson(connection, "POST", "/applications/public", body, true);
        String uuid = response.path("uuid").asText(null);
        if (!StringUtils.hasText(uuid)) {
            throw new CoolifyApiException("Coolify public application create did not return an application UUID.", 201, "/applications/public");
        }
        return uuid;
    }

    public String createPostgresDatabase(CoolifyConnection connection,
                                         CoolifyCreatePostgresDatabaseRequest request) {
        ObjectNode body = postgresDatabaseBody(request);
        JsonNode response = requestJson(connection, "POST", "/databases/postgresql", body, true);
        String uuid = response.path("uuid").asText(null);
        if (!StringUtils.hasText(uuid)) {
            throw new CoolifyApiException("Coolify PostgreSQL database create did not return a database UUID.", 201, "/databases/postgresql");
        }
        return uuid;
    }

    public void updatePostgresDatabase(CoolifyConnection connection,
                                       String uuid,
                                       CoolifyCreatePostgresDatabaseRequest request) {
        requestJson(
            connection,
            "PATCH",
            "/databases/" + encodePath(uuid),
            postgresDatabaseUpdateBody(request),
            true
        );
    }

    public void updateDockerImageApplication(CoolifyConnection connection,
                                             String uuid,
                                             CoolifyCreateDockerImageApplicationRequest request) {
        requestJson(
            connection,
            "PATCH",
            "/applications/" + encodePath(uuid),
            dockerImageApplicationUpdateBody(request),
            true
        );
    }

    /** Software-only update: does not alter placement, capacity, domains or persistent storage. */
    public void updateApplicationImage(CoolifyConnection connection, String uuid, String repository, String immutableDigest) {
        if (repository == null || repository.isBlank() || immutableDigest == null || !immutableDigest.matches("sha256:[a-f0-9]{64}"))
            throw new IllegalArgumentException("An immutable image digest is required.");
        var body = objectMapper.createObjectNode().put("docker_registry_image_name", repository)
            .put("docker_registry_image_tag", "sha256-" + immutableDigest.substring("sha256:".length()));
        requestJson(connection, "PATCH", "/applications/" + encodePath(uuid), body, true);
    }

    void resizeFleetRuntime(CoolifyConnection connection, String uuid, boolean embedded) {
        var body = objectMapper.createObjectNode();
        var settings = FleetPlacement.limits(embedded);
        writeRuntimeSettings(body,settings);
        requestJson(connection,"PATCH","/applications/" + encodePath(uuid), body,true);
        CoolifyApplicationCapacity.requireReadback(getApplication(connection,uuid).orElseThrow(),
            settings,"FLEET_CAPACITY_DRIFT");
    }

    public void updatePublicApplication(CoolifyConnection connection,
                                        String uuid,
                                        CoolifyCreatePublicApplicationRequest request) {
        requestJson(
            connection,
            "PATCH",
            "/applications/" + encodePath(uuid),
            publicApplicationUpdateBody(request),
            true
        );
    }

    public void updateApplicationDomains(CoolifyConnection connection, String uuid, String domains) {
        ObjectNode body = objectMapper.createObjectNode();
        put(body, "domains", domains);
        requestJson(
            connection,
            "PATCH",
            "/applications/" + encodePath(uuid),
            body,
            true
        );
    }

    /** Repair changes only the explicitly reviewed immutable image, never the application's configuration. */

    /** Private callers hash this complete inventory; no secret values belong in public repair receipts. */


    public void configurePrivateApplicationNetwork(CoolifyConnection connection,
                                                   String uuid,
                                                   String internalName) {
        ObjectNode body = objectMapper.createObjectNode();
        body.put("custom_network_aliases", requireText(internalName, "custom network alias"));
        body.put("connect_to_docker_network", true);
        requestJson(
            connection,
            "PATCH",
            "/applications/" + encodePath(uuid),
            body,
            true
        );
    }

    public int updateEnvironmentVariables(CoolifyConnection connection, String uuid, List<CoolifyEnvVar> envVars) {
        if (envVars == null || envVars.isEmpty()) {
            return 0;
        }
        Map<EnvIdentity, CoolifyEnvVar> desired = envVars.stream()
            .filter(envVar -> envVar != null && StringUtils.hasText(envVar.key()))
            .collect(Collectors.toMap(
                envVar -> new EnvIdentity(envVar.key().trim(), envVar.preview()),
                envVar -> envVar,
                (left, right) -> right,
                LinkedHashMap::new
            ));
        if (desired.isEmpty()) {
            return 0;
        }

        JsonNode existing = environmentInventory(connection, uuid);
        Map<EnvIdentity, List<CoolifyEnvRecord>> existingByIdentity = environmentRecords(existing, desired.keySet());
        // A restricted controller omits protected values. Absence is not evidence of a
        // stale secret and must not trigger delete-and-recreate on an embedded upgrade.
        var placement = desired.get(new EnvIdentity(ConnectorPlacement.SELECTOR, false));
        if (placement != null && ConnectorPlacement.EMBEDDED.name().equals(placement.value())
            && existingByIdentity.entrySet().stream().anyMatch(entry ->
                desired.get(entry.getKey()).shownOnce() && entry.getValue().stream().anyMatch(row -> row.value() == null))) {
            return replaceReviewedEnvironment(connection, uuid, envVars);
        }
        List<CoolifyEnvVar> changed = new ArrayList<>();
        for (Map.Entry<EnvIdentity, CoolifyEnvVar> entry : desired.entrySet()) {
            List<CoolifyEnvRecord> records = existingByIdentity.getOrDefault(entry.getKey(), List.of());
            if (records.stream().anyMatch(record -> environmentMatches(record, entry.getValue()))) {
                continue;
            }
            String desiredValue = entry.getValue().value() == null ? "" : entry.getValue().value();
            boolean replaceSecret = entry.getValue().shownOnce()
                && records.stream().noneMatch(record -> Objects.equals(record.value(), desiredValue));
            if (replaceSecret) {
                for (CoolifyEnvRecord record : records) {
                    deleteEnvironmentVariable(connection, uuid, record.uuid());
                }
            }
            changed.add(entry.getValue());
        }

        List<CoolifyEnvVar> bulkEnvVars = changed.stream()
            .filter(envVar -> !envVar.preview())
            .toList();
        int updated = 0;
        if (!bulkEnvVars.isEmpty()) {
            updated += updateEnvironmentVariablesBulk(connection, uuid, bulkEnvVars);
        }
        Map<EnvIdentity, List<CoolifyEnvRecord>> previewInventory = changed.isEmpty()
            ? existingByIdentity
            : environmentRecords(environmentInventory(connection, uuid), desired.keySet());
        for (CoolifyEnvVar envVar : changed) {
            if (!envVar.preview()) {
                continue;
            }
            List<CoolifyEnvRecord> records = previewInventory.getOrDefault(new EnvIdentity(envVar.key().trim(), true), List.of());
            if (records.stream().anyMatch(record -> environmentMatches(record, envVar))) {
                continue;
            }
            if (records.isEmpty()) {
                requestJson(connection, "POST", "/applications/" + encodePath(uuid) + "/envs", envBody(envVar), true);
            } else {
                updateEnvironmentVariable(connection, uuid, envVar);
            }
            updated++;
        }
        JsonNode reconciled = changed.isEmpty() ? existing : environmentInventory(connection, uuid);
        deduplicateEnvironmentVariables(connection, uuid, desired, reconciled);
        return updated;
    }

    // A reviewed controller may update locked values, but cannot read or delete
    // them. Replace both variants in one call and independently check the shape.
    int replaceReviewedEnvironment(CoolifyConnection connection, String uuid, List<CoolifyEnvVar> variables) {
        String path = "/applications/" + encodePath(uuid) + "/envs";
        Map<EnvIdentity,CoolifyEnvVar> desired = new LinkedHashMap<>();
        for (var v : variables) {
            if (!StringUtils.hasText(v.key()) || !v.key().equals(v.key().trim())
                || desired.put(new EnvIdentity(v.key(),v.preview()),v)!=null)
                throw new CoolifyApiException("Ambiguous reviewed settings.",409,path);
        }
        if (desired.isEmpty()) throw new CoolifyApiException("Empty reviewed settings.",409,path);
        var prior = environmentRecords(environmentInventory(connection,uuid),desired.keySet());
        for (var entry : prior.entrySet()) {
            var rows = entry.getValue();
            if (rows.size()!=1 || (rows.getFirst().shownOnce() && !desired.get(entry.getKey()).shownOnce()))
                throw new CoolifyApiException("Conflicting reviewed settings.",409,path);
        }
        // Older Coolify versions mirror new runtime keys into preview while their bulk
        // handler still holds the old preview list. Create the protected preview first
        // so a second, unprotected copy cannot be generated by the runtime key.
        var ordered = variables.stream().sorted(Comparator.comparing(CoolifyEnvVar::preview).reversed()).toList();
        int updated = updateEnvironmentVariablesBulk(connection,uuid,ordered);
        if (updated!=desired.size()) throw new CoolifyApiException("Incomplete settings acknowledgement.",409,path);
        var readback = environmentRecords(environmentInventory(connection,uuid),desired.keySet());
        for (var entry : desired.entrySet()) {
            var rows = readback.getOrDefault(entry.getKey(),List.of());
            var expected = entry.getValue();
            if (rows.size()!=1) throw new CoolifyApiException("Missing or duplicate reviewed setting.",409,path);
            var row = rows.getFirst();
            if (row.buildtime() || !row.runtime() || row.shownOnce()!=expected.shownOnce()
                || row.literal()!=expected.literal() || row.multiline()!=expected.multiline()
                || (row.value()!=null && !environmentMatches(row,expected)))
                throw new CoolifyApiException("Reviewed settings changed at the controller.",409,path);
        }
        return updated;
    }

    public String requireRuntimeEnvironmentValue(CoolifyConnection connection, String uuid, String key) {
        var matches = environmentRecords(environmentInventory(connection, uuid), Set.of(new EnvIdentity(key, false)))
            .getOrDefault(new EnvIdentity(key, false), List.of());
        if (matches.size() != 1 || matches.getFirst().value() == null || !matches.getFirst().runtime()
            || matches.getFirst().buildtime()) {
            throw new CoolifyApiException("Exact runtime environment evidence is required.", 409,
                "/applications/" + encodePath(uuid) + "/envs");
        }
        return matches.getFirst().value();
    }

    // An independent operator reads this non-secret literal on the controller and worker
    // for a time-limited publication review. The deployment token cannot read values.
    // This proof is never accepted for credentials or for arbitrary environment keys.
    public void requireReviewedAssistantMount(CoolifyConnection connection, String uuid, String revision) {
        final String key = "SPRING_CONFIG_ADDITIONAL_LOCATION";
        final String mount = "file:/published/provider.properties,file:/published/workflow.properties";
        JsonNode found = null;
        for (var item : environmentInventory(connection, uuid)) {
            if (!key.equals(item.path("key").asText().trim()) || item.path("is_preview").asBoolean()) continue;
            if (found != null || !item.path("uuid").isTextual() || item.path("uuid").asText().isBlank()
                || !item.path("updated_at").isTextual() || item.path("updated_at").asText().isBlank()
                || !item.path("is_runtime").isBoolean() || !item.path("is_runtime").booleanValue()
                || !item.path("is_literal").isBoolean() || !item.path("is_literal").booleanValue()
                || !List.of("is_preview", "is_multiline", "is_shown_once", "is_buildtime").stream()
                    .allMatch(k -> item.path(k).isBoolean() && !item.path(k).booleanValue())
                || item.hasNonNull("value") && !mount.equals(item.path("value").textValue())
                || item.hasNonNull("real_value") && !mount.equals(item.path("real_value").textValue()))
                throw mountDrift(uuid);
            found = item;
        }
        if (found == null) throw mountDrift(uuid);
        String proof = String.join("\n", uuid, found.path("uuid").textValue(), found.path("updated_at").textValue(), mount);
        try {
            var digest = java.security.MessageDigest.getInstance("SHA-256").digest(proof.getBytes(StandardCharsets.UTF_8));
            if (!java.util.HexFormat.of().formatHex(digest).equals(revision)) throw mountDrift(uuid);
        } catch (java.security.NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    private CoolifyApiException mountDrift(String uuid) {
        return new CoolifyApiException("Reviewed assistant mount evidence changed.", 409,
            "/applications/" + encodePath(uuid) + "/envs");
    }

    private JsonNode environmentInventory(CoolifyConnection connection, String uuid) {
        JsonNode inventory = requestJson(
            connection,
            "GET",
            "/applications/" + encodePath(uuid) + "/envs",
            null,
            true
        );
        if (inventory == null || !inventory.isArray()) {
            throw new CoolifyApiException(
                "Coolify environment inventory is unavailable for environment reconciliation.",
                502,
                "/applications/" + encodePath(uuid) + "/envs"
            );
        }
        return inventory;
    }

    private Map<EnvIdentity, List<CoolifyEnvRecord>> environmentRecords(
        JsonNode inventory,
        Set<EnvIdentity> desiredIdentities
    ) {
        Map<EnvIdentity, List<CoolifyEnvRecord>> recordsByIdentity = new LinkedHashMap<>();
        int index = 0;
        for (JsonNode item : inventory) {
            String envUuid = textFirst(item, "uuid", "id");
            String key = textFirst(item, "key");
            if (!StringUtils.hasText(envUuid) || !StringUtils.hasText(key)) {
                index++;
                continue;
            }
            EnvIdentity identity = new EnvIdentity(key.trim(), item.path("is_preview").asBoolean(false));
            if (!desiredIdentities.contains(identity)) {
                index++;
                continue;
            }
            recordsByIdentity.computeIfAbsent(identity, ignored -> new ArrayList<>())
                .add(new CoolifyEnvRecord(
                    envUuid,
                    firstNonBlank(textFirst(item, "updated_at", "updatedAt"), textFirst(item, "created_at", "createdAt")),
                    index,
                    item.path("value").isMissingNode() || item.path("value").isNull()
                        ? null
                        : item.path("value").asText(),
                    item.path("is_literal").asBoolean(false),
                    item.path("is_multiline").asBoolean(false),
                    item.path("is_shown_once").asBoolean(false),
                    item.path("is_buildtime").asBoolean(false),
                    item.path("is_runtime").asBoolean(true)
                ));
            index++;
        }
        return recordsByIdentity;
    }

    private boolean environmentMatches(CoolifyEnvRecord record, CoolifyEnvVar desired) {
        String desiredValue = desired.value() == null ? "" : desired.value();
        return Objects.equals(record.value(), desiredValue)
            && record.literal() == desired.literal()
            && record.multiline() == desired.multiline()
            && record.shownOnce() == desired.shownOnce()
            && !record.buildtime()
            && record.runtime();
    }

    /** Reconcile exact feature-owned keys without silently keeping an inactive paid feature enabled. */
    public int deleteObsoleteEnvironmentVariables(
        CoolifyConnection connection, String uuid, Set<String> ownedKeys, Set<String> desiredKeys
    ) {
        if (ownedKeys == null || desiredKeys == null) {
            throw new IllegalArgumentException("Complete environment ownership and desired keys are required.");
        }
        if (ownedKeys.isEmpty()) {
            return 0;
        }
        return deleteObsoleteEnvironmentVariables(connection, uuid, ownedKeys::contains, desiredKeys);
    }

    int reconcileEmbeddedConnectorKeys(CoolifyConnection connection, String uuid, Set<String> desiredKeys) {
        return deleteObsoleteEnvironmentVariables(connection, uuid,
            key -> key.startsWith(ConnectorPlacement.PREFIX) || key.equals(ConnectorPlacement.SELECTOR), desiredKeys);
    }

    private int deleteObsoleteEnvironmentVariables(CoolifyConnection connection, String uuid,
            java.util.function.Predicate<String> owned, Set<String> desiredKeys) {
        JsonNode inventory = requestJson(connection, "GET", "/applications/" + encodePath(uuid) + "/envs", null, true);
        if (inventory == null || !inventory.isArray()) {
            throw new CoolifyApiException("Coolify environment inventory is unavailable for feature reconciliation.",
                502, "/applications/" + encodePath(uuid) + "/envs");
        }
        Set<String> obsolete = new java.util.HashSet<>();
        for (JsonNode item : inventory) {
            String key = textFirst(item, "key");
            if (key != null && owned.test(key) && !desiredKeys.contains(key)) {
                obsolete.add(key);
            }
        }
        return deleteEnvironmentVariablesByKey(connection, uuid, obsolete);
    }

    // A recovered connector must already be clean in both normal and preview environments.
    void requireEnvironmentAbsent(CoolifyConnection connection, String uuid, Set<String> forbidden) {
        var path = "/applications/" + encodePath(uuid) + "/envs";
        var rows = requestJson(connection,"GET",path,null,true);
        if (rows==null || !rows.isArray() || rows.isEmpty())
            throw new CoolifyApiException("Missing restricted connector environment inventory.",502,path);
        for (var row:rows) {
            String key = row.path("key").textValue();
            if (!StringUtils.hasText(key) || forbidden.contains(key.trim()))
                throw new CoolifyApiException("Review both connector environments before recovery.",409,path);
        }
    }

    public int deleteEnvironmentVariablesByKey(
        CoolifyConnection connection,
        String uuid,
        Set<String> keys
    ) {
        Set<String> normalizedKeys = keys == null
            ? Set.of()
            : keys.stream()
                .filter(StringUtils::hasText)
                .map(String::trim)
                .collect(Collectors.toSet());
        if (normalizedKeys.isEmpty()) {
            return 0;
        }
        JsonNode response = requestJson(
            connection,
            "GET",
            "/applications/" + encodePath(uuid) + "/envs",
            null,
            true
        );
        if (response == null || !response.isArray()) {
            throw new CoolifyApiException(
                "Coolify environment inventory is unavailable for bootstrap cleanup.",
                502,
                "/applications/" + encodePath(uuid) + "/envs"
            );
        }
        int deleted = 0;
        Set<String> observedKeys = new java.util.HashSet<>();
        for (JsonNode item : response) {
            String envUuid = textFirst(item, "uuid", "id");
            String key = textFirst(item, "key");
            if (!StringUtils.hasText(envUuid) || !normalizedKeys.contains(key)) {
                continue;
            }
            observedKeys.add(key);
            deleteEnvironmentVariable(connection, uuid, envUuid);
            deleted++;
        }
        if (!observedKeys.containsAll(normalizedKeys)) {
            throw new CoolifyApiException(
                "Coolify bootstrap environment cleanup could not find every expected credential key.",
                409,
                "/applications/" + encodePath(uuid) + "/envs"
            );
        }
        JsonNode remaining = requestJson(
            connection,
            "GET",
            "/applications/" + encodePath(uuid) + "/envs",
            null,
            true
        );
        if (remaining == null || !remaining.isArray()) {
            throw new CoolifyApiException("Coolify environment cleanup readback is unavailable.",
                502, "/applications/" + encodePath(uuid) + "/envs");
        }
        for (JsonNode item : remaining) {
            if (normalizedKeys.contains(textFirst(item, "key"))) {
                throw new CoolifyApiException(
                    "Coolify bootstrap environment cleanup could not be verified.",
                    409,
                    "/applications/" + encodePath(uuid) + "/envs"
                );
            }
        }
        return deleted;
    }

    public CoolifyApplicationStorageSummary reconcilePersistentDirectoryStorage(
        CoolifyConnection connection,
        String applicationUuid,
        String name,
        String hostPath,
        String mountPath
    ) {
        String safeApplicationUuid = requireText(applicationUuid, "application UUID");
        String safeName = requireText(name, "storage name");
        String safeHostPath = requireAbsolutePath(hostPath, "storage host path");
        String safeMountPath = requireAbsolutePath(mountPath, "storage mount path");
        List<CoolifyApplicationStorageSummary> existing = listApplicationStorages(connection, safeApplicationUuid);
        Optional<CoolifyApplicationStorageSummary> exact = existing.stream()
            .filter(storage -> matchesDirectoryStorage(storage, safeHostPath, safeMountPath))
            .findFirst();
        if (exact.isPresent()) {
            return exact.get();
        }
        if (existing.stream().anyMatch(storage -> safeMountPath.equals(storage.mountPath()))) {
            throw new IllegalStateException(
                "Coolify application already has a different storage mapped at " + safeMountPath + "."
            );
        }

        ObjectNode body = objectMapper.createObjectNode();
        // Only the reviewed native pin changes the request contract; existing SaaS targets retain theirs.
        if (connection.config() != null && "4.7.9".equals(connection.config().apiVersionPinned())) {
            body.put("type", "file");
            body.put("is_directory", true);
            body.put("fs_path", safeHostPath);
        } else {
            body.put("type", "persistent");
            body.put("name", safeName);
            body.put("host_path", safeHostPath);
        }
        body.put("mount_path", safeMountPath);
        requestJson(
            connection,
            "POST",
            "/applications/" + encodePath(safeApplicationUuid) + "/storages",
            body,
            true
        );

        return listApplicationStorages(connection, safeApplicationUuid).stream()
            .filter(storage -> matchesDirectoryStorage(storage, safeHostPath, safeMountPath))
            .findFirst()
            .orElseThrow(() -> new IllegalStateException(
                "Coolify did not expose the reconciled document source storage mapping."
            ));
    }

    private boolean matchesDirectoryStorage(CoolifyApplicationStorageSummary storage, String hostPath, String mountPath) {
        return mountPath.equals(storage.mountPath()) && hostPath.equals(storage.hostPath())
            && ("persistent".equals(storage.type())
                || ("file".equals(storage.type()) && storage.directory() && !storage.raw().path("is_host_file").asBoolean(false)));
    }

    public CoolifyApplicationStorageSummary reconcilePersistentVolumeStorage(
        CoolifyConnection connection,
        String applicationUuid,
        String name,
        String mountPath
    ) {
        String safeApplicationUuid = requireText(applicationUuid, "application UUID");
        String safeName = requireText(name, "storage name");
        String safeMountPath = requireAbsolutePath(mountPath, "storage mount path");
        List<CoolifyApplicationStorageSummary> existing = listApplicationStorages(connection, safeApplicationUuid);
        Optional<CoolifyApplicationStorageSummary> exact = existing.stream()
            .filter(storage -> safeMountPath.equals(storage.mountPath()))
            .filter(storage -> "persistent".equals(storage.type()))
            .filter(storage -> !StringUtils.hasText(storage.hostPath()))
            .findFirst();
        if (exact.isPresent()) {
            return exact.get();
        }
        if (existing.stream().anyMatch(storage -> safeMountPath.equals(storage.mountPath()))) {
            throw new IllegalStateException(
                "Coolify application already has a different storage mapped at " + safeMountPath + "."
            );
        }

        ObjectNode body = objectMapper.createObjectNode();
        body.put("type", "persistent");
        body.put("name", safeName);
        body.put("mount_path", safeMountPath);
        requestJson(
            connection,
            "POST",
            "/applications/" + encodePath(safeApplicationUuid) + "/storages",
            body,
            true
        );

        return listApplicationStorages(connection, safeApplicationUuid).stream()
            .filter(storage -> safeMountPath.equals(storage.mountPath()))
            .filter(storage -> "persistent".equals(storage.type()))
            .filter(storage -> !StringUtils.hasText(storage.hostPath()))
            .findFirst()
            .orElseThrow(() -> new IllegalStateException(
                "Coolify did not expose the reconciled persistent volume mapping."
            ));
    }

    public List<CoolifyApplicationStorageSummary> listApplicationStorages(
        CoolifyConnection connection,
        String applicationUuid
    ) {
        return listStorages(connection, "applications", applicationUuid, "application");
    }

    public List<CoolifyApplicationStorageSummary> listDatabaseStorages(
        CoolifyConnection connection,
        String databaseUuid
    ) {
        return listStorages(connection, "databases", databaseUuid, "database");
    }

    private List<CoolifyApplicationStorageSummary> listStorages(
        CoolifyConnection connection,
        String resourcePath,
        String resourceUuid,
        String resourceLabel
    ) {
        JsonNode response = requestJson(
            connection,
            "GET",
            "/" + resourcePath + "/" + encodePath(requireText(resourceUuid, resourceLabel + " UUID")) + "/storages",
            null,
            true
        );
        List<CoolifyApplicationStorageSummary> storages = new ArrayList<>();
        if (response == null || !response.isObject() || !response.path("persistent_storages").isArray()
            || !response.path("file_storages").isArray()) {
            throw new CoolifyApiException("Coolify storage inventory is malformed.", 502,
                "/" + resourcePath + "/" + encodePath(resourceUuid) + "/storages");
        }
        appendStorages(storages, response.path("persistent_storages"), "persistent");
        appendStorages(storages, response.path("file_storages"), "file");
        return List.copyOf(storages);
    }

    public CoolifyActionResponse deleteApplicationStorage(CoolifyConnection connection,
                                                          String applicationUuid,
                                                          String storageUuid) {
        return action(connection, "DELETE", "/applications/"
            + encodePath(requireText(applicationUuid, "application UUID")) + "/storages/"
            + encodePath(requireText(storageUuid, "storage UUID")));
    }

    // A fresh isolated replacement has throwaway boot keys. Replace them in one request;
    // a scoped recovery controller cannot delete variables or read back their values.
    public void replacePrivateRuntimeSettings(CoolifyConnection connection, String uuid, List<CoolifyEnvVar> settings) {
        if (settings.isEmpty() || settings.stream().anyMatch(v -> v.preview() || !v.shownOnce()
            || !v.literal() || v.multiline() || v.value() == null || v.value().contains("\n") || v.value().contains("\r"))
            || settings.stream().map(CoolifyEnvVar::key).distinct().count() != settings.size()) {
            throw new IllegalArgumentException("Expected distinct runtime-only recovery settings.");
        }
        updateEnvironmentVariablesBulk(connection, uuid, settings);
    }

    private int updateEnvironmentVariablesBulk(CoolifyConnection connection, String uuid, List<CoolifyEnvVar> envVars) {
        ObjectNode body = objectMapper.createObjectNode();
        ArrayNode data = body.putArray("data");
        for (CoolifyEnvVar envVar : envVars) {
            data.add(envBody(envVar));
        }
        JsonNode response = requestJson(connection, "PATCH", "/applications/" + encodePath(uuid) + "/envs/bulk", body, true);
        return response.isArray() ? response.size() : envVars.size();
    }

    private void updateEnvironmentVariable(CoolifyConnection connection, String uuid, CoolifyEnvVar envVar) {
        requestJson(connection, "PATCH", "/applications/" + encodePath(uuid) + "/envs", envBody(envVar), true);
    }

    private void deduplicateEnvironmentVariables(
        CoolifyConnection connection,
        String uuid,
        Map<EnvIdentity, CoolifyEnvVar> desired,
        JsonNode inventory
    ) {
        Map<EnvIdentity, List<CoolifyEnvRecord>> recordsByIdentity = environmentRecords(inventory, desired.keySet());
        for (Map.Entry<EnvIdentity, List<CoolifyEnvRecord>> entry : recordsByIdentity.entrySet()) {
            List<CoolifyEnvRecord> records = entry.getValue();
            if (records.size() < 2) {
                continue;
            }
            records.sort(Comparator
                .comparing((CoolifyEnvRecord record) -> normalizeTimestamp(record.updatedAt()))
                .thenComparingInt(CoolifyEnvRecord::index));
            CoolifyEnvVar expected = desired.get(entry.getKey());
            CoolifyEnvRecord keeper = records.stream()
                .filter(record -> environmentMatches(record, expected))
                .reduce((left, right) -> right)
                .orElse(records.get(records.size() - 1));
            for (CoolifyEnvRecord record : records) {
                if (!record.uuid().equals(keeper.uuid())) {
                    deleteEnvironmentVariable(connection, uuid, record.uuid());
                }
            }
        }
    }

    private void deleteEnvironmentVariable(CoolifyConnection connection, String uuid, String envUuid) {
        requestJson(
            connection,
            "DELETE",
            "/applications/" + encodePath(uuid) + "/envs/" + encodePath(envUuid),
            null,
            true
        );
    }

    private String normalizeTimestamp(String value) {
        return StringUtils.hasText(value) ? value.trim() : "";
    }

    private ObjectNode envBody(CoolifyEnvVar envVar) {
        ObjectNode item = objectMapper.createObjectNode();
        item.put("key", envVar.key());
        item.put("value", envVar.value() == null ? "" : envVar.value());
        item.put("is_preview", envVar.preview());
        item.put("is_literal", envVar.literal());
        item.put("is_multiline", envVar.multiline());
        item.put("is_shown_once", envVar.shownOnce());
        item.put("is_buildtime", false);
        item.put("is_runtime", true);
        return item;
    }

    private String normalizePublicGitRepositoryForCreate(String repository) {
        if (!StringUtils.hasText(repository)) {
            return repository;
        }
        String candidate = repository.trim();
        String lower = candidate.toLowerCase();
        if (lower.startsWith("ssh://git@github.com/")) {
            candidate = "git@github.com:" + candidate.substring("ssh://git@github.com/".length());
        } else if (lower.startsWith("git@github.com:")) {
            return trimTrailingGitSuffix(candidate);
        } else if (!lower.startsWith("https://")
            && !lower.startsWith("http://")
            && !lower.startsWith("git://")) {
            candidate = "https://github.com/" + candidate;
        }
        return trimTrailingGitSuffix(candidate.replaceAll("/+$", ""));
    }

    private String normalizePublicGitRepositoryForUpdate(String repository) {
        if (!StringUtils.hasText(repository)) {
            return repository;
        }
        String candidate = repository.trim();
        String lower = candidate.toLowerCase();
        if (lower.startsWith("https://github.com/") || lower.startsWith("http://github.com/")) {
            candidate = candidate.substring(candidate.indexOf("github.com/") + "github.com/".length());
        } else if (lower.startsWith("ssh://git@github.com/")) {
            candidate = candidate.substring("ssh://git@github.com/".length());
        } else if (lower.startsWith("git@github.com:")) {
            candidate = candidate.substring("git@github.com:".length());
        }
        return trimTrailingGitSuffix(candidate.replaceAll("^/+", "").replaceAll("/+$", ""));
    }

    private String trimTrailingGitSuffix(String value) {
        return value.endsWith(".git") ? value.substring(0, value.length() - ".git".length()) : value;
    }

    public CoolifyActionResponse start(CoolifyConnection connection, String uuid, boolean force, boolean instantDeploy) {
        return action(
            connection,
            "/applications/" + encodePath(uuid) + "/start?force=" + force + "&instant_deploy=" + instantDeploy
        );
    }

    public CoolifyActionResponse stop(CoolifyConnection connection, String uuid, boolean dockerCleanup) {
        return action(connection, "/applications/" + encodePath(uuid) + "/stop?docker_cleanup=" + dockerCleanup);
    }

    public CoolifyActionResponse restart(CoolifyConnection connection, String uuid) {
        return action(connection, "/applications/" + encodePath(uuid) + "/restart");
    }

    public CoolifyActionResponse startDatabase(CoolifyConnection connection, String uuid) {
        return action(connection, "/databases/" + encodePath(uuid) + "/start");
    }

    public CoolifyActionResponse stopDatabase(CoolifyConnection connection, String uuid) {
        return action(connection, "/databases/" + encodePath(uuid) + "/stop");
    }

    public CoolifyActionResponse restartDatabase(CoolifyConnection connection, String uuid) {
        return action(connection, "/databases/" + encodePath(uuid) + "/restart");
    }

    public CoolifyActionResponse delete(CoolifyConnection connection,
                                        String uuid,
                                        boolean deleteConfigurations,
                                        boolean deleteVolumes,
                                        boolean dockerCleanup,
                                        boolean deleteConnectedNetworks) {
        String path = "/applications/" + encodePath(uuid)
            + "?delete_configurations=" + deleteConfigurations
            + "&delete_volumes=" + deleteVolumes
            + "&docker_cleanup=" + dockerCleanup
            + "&delete_connected_networks=" + deleteConnectedNetworks;
        return action(connection, "DELETE", path);
    }

    public String logs(CoolifyConnection connection, String uuid, int lines) {
        int normalizedLines = Math.max(1, Math.min(lines, 1000));
        JsonNode response = requestJson(
            connection,
            "GET",
            "/applications/" + encodePath(uuid) + "/logs?lines=" + normalizedLines,
            null,
            true
        );
        return response.path("logs").asText("");
    }

    public CoolifyActionResponse deleteDatabase(CoolifyConnection connection,
                                                String uuid,
                                                boolean deleteConfigurations,
                                                boolean deleteVolumes,
                                                boolean dockerCleanup,
                                                boolean deleteConnectedNetworks) {
        String path = "/databases/" + encodePath(uuid)
            + "?delete_configurations=" + deleteConfigurations
            + "&delete_volumes=" + deleteVolumes
            + "&docker_cleanup=" + dockerCleanup
            + "&delete_connected_networks=" + deleteConnectedNetworks;
        return action(connection, "DELETE", path);
    }

    public String databaseLogs(CoolifyConnection connection, String uuid, int lines) {
        int normalizedLines = Math.max(1, Math.min(lines, 1000));
        JsonNode response = requestJson(
            connection,
            "GET",
            "/databases/" + encodePath(uuid) + "/logs?lines=" + normalizedLines,
            null,
            true
        );
        return response.path("logs").asText("");
    }

    private CoolifyActionResponse action(CoolifyConnection connection, String path) {
        return action(connection, "POST", path);
    }

    private CoolifyActionResponse action(CoolifyConnection connection, String method, String path) {
        JsonNode response = requestJson(connection, method, path, null, true, false);
        return new CoolifyActionResponse(
            response.path("message").asText("Coolify action accepted."),
            response.path("deployment_uuid").asText(null),
            response
        );
    }

    private ObjectNode dockerImageApplicationBody(CoolifyCreateDockerImageApplicationRequest request) {
        ObjectNode body = objectMapper.createObjectNode();
        put(body, "project_uuid", request.projectUuid());
        put(body, "server_uuid", request.serverUuid());
        put(body, "environment_name", request.environmentName());
        put(body, "environment_uuid", request.environmentUuid());
        put(body, "docker_registry_image_name", request.imageRepository());
        put(body, "docker_registry_image_tag", request.imageTag());
        put(body, "ports_exposes", request.portsExposes());
        put(body, "destination_uuid", request.destinationUuid());
        put(body, "name", request.name());
        put(body, "description", request.description());
        put(body, "domains", request.domains());
        body.put("health_check_enabled", request.healthCheckEnabled());
        put(body, "health_check_path", request.healthCheckPath());
        put(body, "health_check_port", request.healthCheckPort());
        writeRuntimeSettings(body, request.runtimeSettings());
        body.put("instant_deploy", request.instantDeploy());
        body.put("is_force_https_enabled", request.forceHttps());
        body.put("autogenerate_domain", request.autogenerateDomain());
        return body;
    }

    private ObjectNode dockerImageApplicationUpdateBody(CoolifyCreateDockerImageApplicationRequest request) {
        ObjectNode body = objectMapper.createObjectNode();
        put(body, "docker_registry_image_name", request.imageRepository());
        put(body, "docker_registry_image_tag", request.imageTag());
        put(body, "ports_exposes", request.portsExposes());
        put(body, "name", request.name());
        put(body, "description", request.description());
        put(body, "domains", request.domains());
        body.put("health_check_enabled", request.healthCheckEnabled());
        put(body, "health_check_path", request.healthCheckPath());
        put(body, "health_check_port", request.healthCheckPort());
        writeRuntimeSettings(body, request.runtimeSettings());
        body.put("instant_deploy", request.instantDeploy());
        body.put("is_force_https_enabled", request.forceHttps());
        return body;
    }

    private ObjectNode publicApplicationBody(CoolifyCreatePublicApplicationRequest request) {
        ObjectNode body = objectMapper.createObjectNode();
        put(body, "project_uuid", request.projectUuid());
        put(body, "server_uuid", request.serverUuid());
        put(body, "environment_name", request.environmentName());
        put(body, "environment_uuid", request.environmentUuid());
        put(body, "git_repository", normalizePublicGitRepositoryForCreate(request.gitRepository()));
        put(body, "git_branch", request.gitBranch());
        put(body, "build_pack", request.buildPack());
        put(body, "base_directory", request.baseDirectory());
        put(body, "dockerfile_location", request.dockerfileLocation());
        put(body, "ports_exposes", request.portsExposes());
        put(body, "destination_uuid", request.destinationUuid());
        put(body, "name", request.name());
        put(body, "description", request.description());
        put(body, "domains", request.domains());
        body.put("health_check_enabled", request.healthCheckEnabled());
        put(body, "health_check_path", request.healthCheckPath());
        put(body, "health_check_port", request.healthCheckPort());
        writeRuntimeSettings(body, request.runtimeSettings());
        body.put("instant_deploy", request.instantDeploy());
        body.put("is_auto_deploy_enabled", request.autoDeployEnabled());
        body.put("is_force_https_enabled", request.forceHttps());
        body.put("autogenerate_domain", request.autogenerateDomain());
        return body;
    }

    private ObjectNode publicApplicationUpdateBody(CoolifyCreatePublicApplicationRequest request) {
        ObjectNode body = objectMapper.createObjectNode();
        put(body, "git_repository", normalizePublicGitRepositoryForUpdate(request.gitRepository()));
        put(body, "git_branch", request.gitBranch());
        put(body, "build_pack", request.buildPack());
        put(body, "base_directory", request.baseDirectory());
        put(body, "dockerfile_location", request.dockerfileLocation());
        put(body, "ports_exposes", request.portsExposes());
        put(body, "name", request.name());
        put(body, "description", request.description());
        put(body, "domains", request.domains());
        body.put("health_check_enabled", request.healthCheckEnabled());
        put(body, "health_check_path", request.healthCheckPath());
        put(body, "health_check_port", request.healthCheckPort());
        writeRuntimeSettings(body, request.runtimeSettings());
        body.put("instant_deploy", request.instantDeploy());
        body.put("is_auto_deploy_enabled", request.autoDeployEnabled());
        body.put("is_force_https_enabled", request.forceHttps());
        return body;
    }

    private ObjectNode postgresDatabaseBody(CoolifyCreatePostgresDatabaseRequest request) {
        ObjectNode body = objectMapper.createObjectNode();
        put(body, "project_uuid", request.projectUuid());
        put(body, "server_uuid", request.serverUuid());
        put(body, "environment_name", request.environmentName());
        put(body, "environment_uuid", request.environmentUuid());
        put(body, "destination_uuid", request.destinationUuid());
        put(body, "name", request.name());
        put(body, "description", request.description());
        put(body, "image", request.image());
        put(body, "postgres_user", request.postgresUser());
        put(body, "postgres_password", request.postgresPassword());
        put(body, "postgres_db", request.postgresDatabase());
        body.put("is_public", request.isPublic());
        writeDatabaseRuntimeSettings(body, request.runtimeSettings());
        body.put("instant_deploy", request.instantDeploy());
        return body;
    }

    private ObjectNode postgresDatabaseUpdateBody(CoolifyCreatePostgresDatabaseRequest request) {
        ObjectNode body = objectMapper.createObjectNode();
        put(body, "name", request.name());
        put(body, "description", request.description());
        put(body, "image", request.image());
        put(body, "postgres_user", request.postgresUser());
        put(body, "postgres_password", request.postgresPassword());
        put(body, "postgres_db", request.postgresDatabase());
        body.put("is_public", request.isPublic());
        writeDatabaseRuntimeSettings(body, request.runtimeSettings());
        return body;
    }

    private JsonNode requestJson(CoolifyConnection connection,
                                 String method,
                                 String path,
                                 JsonNode body,
                                 boolean failOnNotFound) {
        return requestJson(connection, method, path, body, failOnNotFound, "GET".equals(method));
    }

    private JsonNode requestJson(CoolifyConnection connection,
                                 String method,
                                 String path,
                                 JsonNode body,
                                 boolean failOnNotFound,
                                 boolean retrySafe) {
        try {
            String serializedBody = body == null ? null : objectMapper.writeValueAsString(body);
            // Coolify creation has no idempotency token. A transient response may
            // follow a committed write; return uncertainty rather than creating twice.
            int maxAttempts = retrySafe ? MAX_RETRY_ATTEMPTS : 1;
            for (int attempt = 1; attempt <= maxAttempts; attempt++) {
                HttpRequest.Builder builder = HttpRequest.newBuilder(endpoint(connection, path))
                    .timeout(REQUEST_TIMEOUT)
                    .header("Accept", "application/json")
                    .header("Authorization", "Bearer " + connection.token());
                if (serializedBody == null) {
                    builder.method(method, HttpRequest.BodyPublishers.noBody());
                } else {
                    builder.header("Content-Type", "application/json")
                        .method(method, HttpRequest.BodyPublishers.ofString(serializedBody));
                }

                HttpResponse<String> response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() == 404 && !failOnNotFound) {
                    return null;
                }
                if (response.statusCode() < 200 || response.statusCode() >= 300) {
                    if (isRetryable(response.statusCode()) && attempt < maxAttempts) {
                        sleepBeforeRetry(response, attempt);
                        continue;
                    }
                    throw new CoolifyApiException(
                        "Coolify API request failed with HTTP " + response.statusCode() + " for " + sanitizedPath(path) + ".",
                        response.statusCode(),
                        sanitizedPath(path)
                    );
                }
                // Preview settings can require hundreds of separate writes. Leave room
                // for other callers and wait out the minute, never replay a mutation.
                if (pauseSettingsBatch(path, response.headers())) {
                    Thread.sleep(Duration.ofSeconds(61));
                }
                return readJson(response.body());
            }
            throw new CoolifyApiException(
                "Coolify API request failed after retries for " + sanitizedPath(path) + ".",
                502,
                sanitizedPath(path)
            );
        } catch (CoolifyApiException ex) {
            throw ex;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw upstreamFailure(path, "Coolify API request interrupted", ex);
        } catch (IOException ex) {
            throw upstreamFailure(path, "Coolify API transport failed", ex);
        } catch (RuntimeException ex) {
            throw upstreamFailure(path, "Coolify API request failed", ex);
        }
    }

    private CoolifyApiException upstreamFailure(String path, String message, Throwable cause) {
        return new CoolifyApiException(
            message + " for " + sanitizedPath(path) + ".",
            502,
            sanitizedPath(path),
            cause
        );
    }

    static boolean pauseSettingsBatch(String path, java.net.http.HttpHeaders headers) {
        if (!path.startsWith("/applications/") || !path.contains("/envs")) return false;
        try {
            return headers.firstValueAsLong("X-RateLimit-Limit").orElse(0) >= 20
                && headers.firstValueAsLong("X-RateLimit-Remaining").orElse(Long.MAX_VALUE) <= 5;
        } catch (NumberFormatException invalidHeader) {
            return false;
        }
    }

    private boolean isRetryable(int statusCode) {
        return statusCode == 429 || (statusCode >= 500 && statusCode < 600);
    }

    private void sleepBeforeRetry(HttpResponse<?> response, int attempt) throws InterruptedException {
        Duration delay = response.headers()
            .firstValue("Retry-After")
            .flatMap(this::parseRetryAfter)
            .orElse(RETRY_BASE_DELAY.multipliedBy(1L << Math.max(0, attempt - 1)));
        Thread.sleep(Math.min(delay.toMillis(), MAX_RETRY_DELAY.toMillis()));
    }

    private Optional<Duration> parseRetryAfter(String value) {
        if (!StringUtils.hasText(value)) {
            return Optional.empty();
        }
        try {
            long seconds = Long.parseLong(value.trim());
            if (seconds < 0) {
                return Optional.empty();
            }
            return Optional.of(Duration.ofSeconds(Math.min(seconds, 30)));
        } catch (NumberFormatException ex) {
            return Optional.empty();
        }
    }

    private void appendStorages(List<CoolifyApplicationStorageSummary> target, JsonNode values, String type) {
        if (values == null || !values.isArray()) {
            return;
        }
        for (JsonNode value : values) {
            target.add(new CoolifyApplicationStorageSummary(
                textFirst(value, "uuid", "id"),
                type,
                textFirst(value, "name"),
                textFirst(value, "mount_path", "mountPath"),
                firstNonBlank(textFirst(value, "host_path", "hostPath"), textFirst(value, "fs_path", "fsPath")),
                value.path("is_directory").asBoolean(false),
                value
            ));
        }
    }

    private URI endpoint(CoolifyConnection connection, String path) {
        String baseUrl = connection.baseUrl();
        if (baseUrl.endsWith("/")) {
            baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        }
        if (!baseUrl.endsWith("/api/v1")) {
            baseUrl += "/api/v1";
        }
        return URI.create(baseUrl + (path.startsWith("/") ? path : "/" + path));
    }

    private CoolifyApplicationSummary toApplication(JsonNode node) {
        return new CoolifyApplicationSummary(
            node.path("uuid").asText(null),
            node.path("name").asText(null),
            node.path("fqdn").asText(null),
            node.path("status").asText(null),
            node.path("docker_registry_image_name").asText(null),
            node.path("docker_registry_image_tag").asText(null),
            node
        );
    }

    private CoolifyDatabaseSummary toDatabase(JsonNode node) {
        return new CoolifyDatabaseSummary(
            textFirst(node, "uuid", "id"),
            textFirst(node, "name"),
            textFirst(node, "status"),
            firstNonBlank(textFirst(node, "type", "database_type", "databaseType"), textFirst(node, "kind")),
            textFirst(node, "postgres_user", "postgresUser", "username"),
            textFirst(node, "postgres_db", "postgresDb", "database", "databaseName"),
            node
        );
    }

    private CoolifyProjectSummary toProject(JsonNode node) {
        return new CoolifyProjectSummary(
            textFirst(node, "uuid"),
            textFirst(node, "name"),
            textFirst(node, "description"),
            node
        );
    }

    private CoolifyDeploymentSummary toDeployment(JsonNode node) {
        JsonNode application = node.path("application");
        return new CoolifyDeploymentSummary(
            textFirst(node, "deployment_uuid", "deploymentUuid", "uuid"),
            firstNonBlank(textFirst(node, "application_name", "applicationName"), textFirst(application, "name")),
            textFirst(application, "uuid"),
            textFirst(node, "status", "state", "deployment_status"),
            textFirst(node, "commit"),
            textFirst(node, "commit_message", "commitMessage"),
            textFirst(node, "created_at", "createdAt"),
            textFirst(node, "updated_at", "updatedAt"),
            textFirst(node, "finished_at", "finishedAt"),
            node
        );
    }

    private CoolifyEnvironmentSummary toEnvironment(String projectUuid, JsonNode node) {
        return new CoolifyEnvironmentSummary(
            textFirst(node, "uuid"),
            textFirst(node, "name"),
            projectUuid,
            textFirst(node, "description"),
            node
        );
    }

    private Optional<CoolifyDestinationPlacement> destinationPlacementFromArray(JsonNode destinations,
                                                                                 String destinationUuid,
                                                                                 String verificationSource) {
        if (destinations == null || !destinations.isArray()) {
            return Optional.empty();
        }
        for (JsonNode destination : destinations) {
            Optional<CoolifyDestinationPlacement> placement = destinationPlacement(
                destination,
                destinationUuid,
                verificationSource
            );
            if (placement.isPresent()) {
                return placement;
            }
        }
        return Optional.empty();
    }

    private Optional<CoolifyDestinationPlacement> destinationPlacementFromResources(JsonNode resources,
                                                                                     String destinationUuid) {
        if (resources == null || !resources.isArray()) {
            return Optional.empty();
        }
        for (JsonNode resource : resources) {
            Optional<CoolifyDestinationPlacement> placement = destinationPlacement(
                resource.path("destination"),
                destinationUuid,
                "RESOURCE_INVENTORY"
            );
            if (placement.isPresent()) {
                return placement;
            }
        }
        return Optional.empty();
    }

    private Optional<CoolifyDestinationPlacement> destinationPlacement(JsonNode destination,
                                                                        String destinationUuid,
                                                                        String verificationSource) {
        if (destination == null || destination.isMissingNode() || destination.isNull() || !destination.isObject()) {
            return Optional.empty();
        }
        String resolvedDestinationUuid = textFirst(destination, "uuid");
        if (!StringUtils.hasText(resolvedDestinationUuid) || !resolvedDestinationUuid.equals(destinationUuid)) {
            return Optional.empty();
        }
        String resolvedServerUuid = firstNonBlank(
            textFirst(destination, "server_uuid", "serverUuid"),
            textFirst(destination.path("server"), "uuid")
        );
        return Optional.of(new CoolifyDestinationPlacement(
            resolvedDestinationUuid,
            resolvedServerUuid,
            verificationSource,
            destination
        ));
    }

    private JsonNode readJson(String value) {
        try {
            if (value == null || value.isBlank()) {
                return objectMapper.createObjectNode();
            }
            return objectMapper.readTree(value);
        } catch (Exception ex) {
            return objectMapper.getNodeFactory().textNode(value);
        }
    }

    private String textFirst(JsonNode node, String... fields) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }
        for (String field : fields) {
            JsonNode value = node.path(field);
            if (value.isMissingNode() || value.isNull()) {
                continue;
            }
            String text = value.asText(null);
            if (StringUtils.hasText(text)) {
                return text.trim();
            }
        }
        return null;
    }

    private String firstNonBlank(String left, String right) {
        return StringUtils.hasText(left) ? left.trim() : StringUtils.hasText(right) ? right.trim() : null;
    }

    private void put(ObjectNode body, String field, String value) {
        if (StringUtils.hasText(value)) {
            body.put(field, value.trim());
        }
    }

    private void writeRuntimeSettings(ObjectNode body, CoolifyApplicationRuntimeSettings settings) {
        if (settings == null) {
            return;
        }
        put(body, "health_check_interval", settings.healthCheckIntervalSeconds());
        put(body, "health_check_timeout", settings.healthCheckTimeoutSeconds());
        put(body, "health_check_retries", settings.healthCheckRetries());
        put(body, "health_check_start_period", settings.healthCheckStartPeriodSeconds());
        put(body, "limits_memory", settings.limitsMemory());
        put(body, "limits_memory_swap", settings.limitsMemorySwap());
        put(body, "limits_memory_reservation", settings.limitsMemoryReservation());
        put(body, "limits_cpus", settings.limitsCpus());
        putCpuSet(body, settings.limitsCpuSet());
    }

    private void writeDatabaseRuntimeSettings(ObjectNode body, CoolifyDatabaseRuntimeSettings settings) {
        if (settings == null) {
            return;
        }
        put(body, "limits_memory", settings.limitsMemory());
        put(body, "limits_memory_swap", settings.limitsMemorySwap());
        put(body, "limits_memory_reservation", settings.limitsMemoryReservation());
        put(body, "limits_cpus", settings.limitsCpus());
        putCpuSet(body, settings.limitsCpuSet());
    }

    private void putCpuSet(ObjectNode body, String value) {
        // Empty explicitly clears an old affinity; null leaves an unmanaged setting untouched.
        if (value != null) body.put("limits_cpuset", value.trim());
    }

    private void put(ObjectNode body, String field, Integer value) {
        if (value != null) {
            body.put(field, value);
        }
    }

    private String requireText(String value, String field) {
        if (!StringUtils.hasText(value)) {
            throw new IllegalArgumentException("Coolify " + field + " is required.");
        }
        return value.trim();
    }

    private String requireAbsolutePath(String value, String field) {
        String candidate = requireText(value, field);
        if (!candidate.startsWith("/") || candidate.contains("..") || candidate.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("Coolify " + field + " must be an absolute normalized path.");
        }
        return candidate.replaceAll("/+$", "");
    }

    private String encodePath(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private String sanitizedPath(String path) {
        int queryStart = path.indexOf('?');
        return queryStart < 0 ? path : path.substring(0, queryStart);
    }

    private record EnvIdentity(String key, boolean preview) {
    }

    private record CoolifyEnvRecord(
        String uuid,
        String updatedAt,
        int index,
        String value,
        boolean literal,
        boolean multiline,
        boolean shownOnce,
        boolean buildtime,
        boolean runtime
    ) {
    }
}
