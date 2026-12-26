package com.ai.fabric.platform.backend.deployment.customerhosted;

import com.ai.fabric.platform.backend.deployment.authority.RuntimeAuthorityBinding;
import com.ai.fabric.platform.backend.deployment.entity.*;
import com.ai.fabric.platform.backend.deployment.model.RailwayEnvVarSummary;
import com.ai.fabric.platform.backend.deployment.service.RailwayProvisioningPlanService;
import com.ai.fabric.platform.backend.deployment.service.ConnectorPlacement;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.regex.Pattern;
import java.util.zip.*;
import org.springframework.stereotype.Component;

/** Pure package generation: published runtime projections, never a draft or an existing host environment. */
@Component
public class CustomerHostedBundlePackager {
    private static final Pattern REF = Pattern.compile("\\$\\{(?:secret:)?([A-Z][A-Z0-9_]{1,127})}");
    private static final Pattern REQUIRED_INPUT = Pattern.compile("\\$\\{([A-Z][A-Z0-9_]{1,127}):\\?[^}]*}");
    private static final Set<String> OPTIONAL_LOCAL = Set.of("CUSTOMER_DOCUMENTS_S3_PREFIX", "CUSTOMER_DOCUMENTS_S3_SESSION_TOKEN");
    private static final String POSTGRES = "postgres:16.15-alpine@sha256:0cefaabd882e42bcb2a2f3dc56d3ce4770560ba62fd7f197f1a2e008fd5731ab";
    private final RailwayProvisioningPlanService plans;
    private final ObjectMapper mapper;
    public CustomerHostedBundlePackager(RailwayProvisioningPlanService plans, ObjectMapper mapper) {
        this.plans = plans; this.mapper = mapper;
    }
    public PackageContents materialize(DeploymentEntity deployment, DeploymentVersionEntity version,
            DeploymentReleaseEntity release, DeploymentSourceArtifactEntity source,
            RuntimeAuthorityBinding binding, RuntimeAuthorityBinding.EnvironmentPlan authority) {
        var placement = ConnectorPlacement.from(CustomerHostedPolicy.tree(version.getProviderConfigJson(), mapper));
        placement.requireCompatible(version, source, CustomerHostedPolicy.tree(version.getSecurityConfigJson(), mapper), mapper);
        boolean embedded = placement == ConnectorPlacement.EMBEDDED;
        var plan = plans.buildCustomerHostedPlan(deployment, version);
        Map<String, String> runtime = environment(plan.services().runtime().env(), authority.runtime());
        Map<String, String> connector = environment(plan.services().restConnector().env(), authority.connector());
        runtime.put("PLATFORM_COOLIFY_SERVICE_ROLE", "runtime");
        runtime.put("PORT", "8097");
        runtime.put("PLATFORM_DEPLOYMENT_VERSION_ID", version.getId());
        runtime.put("LOOMAI_RUNTIME_TARGET_PROFILE_ID", release.getTargetProfileId());
        runtime.put("LOOMAI_RUNTIME_RELEASE_ID", release.getId());
        runtime.put("LOOMAI_PROVIDER_BUDGET_ENABLED", "false");
        runtime.put("SPRING_DATASOURCE_URL", "jdbc:postgresql://postgres:5432/brain");
        runtime.put("SPRING_DATASOURCE_USERNAME", "brain");
        runtime.put("SPRING_DATASOURCE_PASSWORD", input("POSTGRES_PASSWORD"));
        runtime.put("SPRING_DATASOURCE_DRIVER_CLASS_NAME", "org.postgresql.Driver");
        runtime.put("SPRING_FLYWAY_ENABLED", "true");
        runtime.put("SPRING_FLYWAY_CLEAN_DISABLED", "true");
        runtime.put("AI_VECTOR_DB_LUCENE_INDEX_PATH", "/app/data/lucene");
        runtime.put("JAVA_OPTS", "${RUNTIME_JAVA_OPTS:--Xms128m -Xmx768m}");
        runtime.put("CORS_ALLOWED_ORIGIN_PATTERNS", "");
        connector.put("PLATFORM_COOLIFY_SERVICE_ROLE", "connector");
        connector.put("PORT", "8082");
        connector.put("JAVA_OPTS", "${CONNECTOR_JAVA_OPTS:--Xms64m -Xmx512m}");
        connector.put("REST_CONNECTOR_PERSISTENCE_ENABLED", "true");
        connector.put("REST_CONNECTOR_JDBC_URL", "jdbc:postgresql://postgres:5432/brain");
        connector.put("REST_CONNECTOR_JDBC_USERNAME", "brain_connector");
        connector.put("REST_CONNECTOR_JDBC_PASSWORD", input("CONNECTOR_DATABASE_PASSWORD"));
        connector.put("REST_CONNECTOR_DATABASE_ROLE", "");
        connector.put("REST_CONNECTOR_PERSISTENCE_SCHEMA", "integration_connector");
        connector.put("REST_CONNECTOR_RUNTIME_PROXY_BASE_URL", "http://runtime:8097");
        connector.put("CORS_ALLOWED_ORIGINS", String.join(",", binding.allowedOrigins()));
        connector.put("CORS_ALLOWED_ORIGIN_PATTERNS", "");
        for (var env : List.of(runtime, connector)) {
            env.put("PLATFORM_SOURCE_ARTIFACT_ID", source.getId());
            env.put("PLATFORM_SOURCE_ARTIFACT_DIGEST", source.getImageDigest());
            env.put("PLATFORM_SOURCE_ARTIFACT_MANIFEST_HASH", source.getCapabilityManifestHash());
            if (source.getGitCommitSha() != null) env.put("APP_BUILD_COMMIT", source.getGitCommitSha());
        }
        Map<String, String> files = new TreeMap<>();
        files.put("config/ai-actions.yml", version.getActionsArtifactYaml());
        files.put("config/ai-entity-config.yml", version.getEntityArtifactYaml());
        files.put("config/actions-routing.yml", version.getRoutingArtifactYaml());
        files.put("config/ai-prompt-config.json", version.getPromptConfigJson());
        files.put("config/ai-knowledge-source-config.json", version.getKnowledgeSourceConfigJson());
        files.put("config/ai-shell-config.json", version.getShellConfigJson());
        files.put("config/ai-marketplace-dataset-config.json", version.getMarketplaceDatasetConfigJson());
        ObjectNode manifest = (ObjectNode) CustomerHostedPolicy.tree(version.getManifestJson(), mapper).deepCopy();
        ObjectNode security = manifest.withObject("/securityConfig");
        security.put("privateRuntimeAcceptedIssuers", binding.privateIssuer());
        security.put("privateRuntimeAcceptedAudiences", binding.privateAudience());
        security.put("publicRuntimeTokenIssuer", binding.publicIssuer());
        security.put("publicRuntimeAcceptedIssuers", binding.publicIssuer());
        security.put("publicRuntimeAcceptedAudiences", binding.publicAudience());
        security.put("publicRuntimeDefaultAudience", binding.publicAudience());
        security.put("corsAllowedOrigins", String.join(",", binding.allowedOrigins()));
        security.put("corsAllowedOriginPatterns", "");
        if (runtime.containsKey("AUTHZ_BASE_URL") && !"http://connector:8082".equals(runtime.get("AUTHZ_BASE_URL"))) {
            runtime.put("AUTHZ_BASE_URL", input("CUSTOMER_AUTHZ_BASE_URL"));
            security.put("authzBaseUrl", "${CUSTOMER_AUTHZ_BASE_URL}");
        } else if (runtime.containsKey("AUTHZ_BASE_URL")) {
            String policy = embedded ? ConnectorPlacement.ORIGIN : "http://connector:8082";
            runtime.put("AUTHZ_BASE_URL", policy);
            security.put("authzBaseUrl", policy);
        }
        if (runtime.containsKey("AI_FABRIC_CONNECTOR_PUBLIC_BASE_URL")) {
            runtime.put("AI_FABRIC_CONNECTOR_PUBLIC_BASE_URL", input("CUSTOMER_CONNECTOR_PUBLIC_BASE_URL"));
        }
        if (runtime.containsKey("LOOMAI_RUNTIME_PUBLIC_BASE_URL")) runtime.put("LOOMAI_RUNTIME_PUBLIC_BASE_URL",
            CustomerHostedPolicy.tree(release.getProvisioningDetailsJson(), mapper).path("runtimeBaseUrl").asText());
        manifest.put("environment", deploymentEnvironment(release));
        manifest.put("customerHostedAuthorityFingerprint", release.getRuntimeAuthorityFingerprint());
        files.put("config/deployment-manifest.json", manifest.toPrettyString());
        files.put("identity.json", mapper.valueToTree(Map.of("contract", CustomerHostedPolicy.CONTRACT,
            "deploymentId", binding.deploymentId(), "customerId", binding.customerId(), "tenantId", binding.tenantId(),
            "targetId", binding.targetProfileId(), "releaseId", release.getId(), "privateIssuer", binding.privateIssuer(),
            "privateAudience", binding.privateAudience(), "runtimeBaseUrl", CustomerHostedPolicy.tree(release.getProvisioningDetailsJson(), mapper).path("runtimeBaseUrl").asText())).toPrettyString());
        files.put("postgres-init/10-connector.sql", """
            \\set ON_ERROR_STOP on
            \\getenv connector_password CONNECTOR_DATABASE_PASSWORD
            CREATE ROLE brain_connector LOGIN PASSWORD :'connector_password';
            CREATE SCHEMA integration_connector AUTHORIZATION brain_connector;
            REVOKE ALL ON SCHEMA integration_connector FROM PUBLIC;
            REVOKE CREATE ON SCHEMA public FROM PUBLIC;
            """);
        String image = source.getImageRepository() + "@" + source.getImageDigest();
        var services = new LinkedHashMap<String, Object>();
        var postgres = new LinkedHashMap<String, Object>();
        postgres.put("image", POSTGRES); postgres.put("restart", "unless-stopped");
        postgres.put("environment", Map.of("POSTGRES_DB", "brain", "POSTGRES_USER", "brain", "POSTGRES_PASSWORD", input("POSTGRES_PASSWORD"),
            "CONNECTOR_DATABASE_PASSWORD", input("CONNECTOR_DATABASE_PASSWORD")));
        postgres.put("volumes", List.of("postgres-data:/var/lib/postgresql/data", "./postgres-init:/docker-entrypoint-initdb.d:ro"));
        postgres.put("healthcheck", health(List.of("CMD-SHELL", "pg_isready -U brain -d brain")));
        limits(postgres, "POSTGRES", "0.25", "512m"); services.put("postgres", postgres);
        if ("MOUNTED_FOLDER".equals(runtime.get("LOOMAI_DOCUMENTS_CONNECTOR_TYPE"))) runtime.put("LOOMAI_DOCUMENTS_UPLOAD_ENABLED", "true");
        if (embedded) runtime.put(ConnectorPlacement.SELECTOR, placement.name());
        services.put("runtime", service(image, runtime, List.of("./config:/opt/loomai/config:ro", "runtime-data:/app/data",
            "${CUSTOMER_DOCUMENTS_DIR:-./documents}:/customer-documents:ro", "document-uploads:/customer-documents/_uploads"), true));
        if (embedded) {
            runtime.put("ACTIONS_CONNECTOR_BASE_URL", ConnectorPlacement.ORIGIN);
            connector.forEach((name, value) -> {
                String key = ConnectorPlacement.connectorKey(name);
                if (key == null) return;
                String resolved = switch (name) {
                    case "REST_CONNECTOR_RUNTIME_PROXY_BASE_URL", "AI_FABRIC_RUNTIME_INTERNAL_BASE_URL",
                         "REST_CONNECTOR_CONVERSATION_CHANNEL_RUNTIME_BASE_URL" -> "http://127.0.0.1:8097";
                    default -> value;
                };
                if (runtime.putIfAbsent(key, resolved) != null)
                    throw CustomerHostedPolicy.conflict("RESERVED_CONNECTOR_ENVIRONMENT_KEY");
            });
        } else {
            services.put("connector", service(image, connector, List.of("./config:/opt/loomai/config:ro", "connector-data:/app/data"), false));
        }
        var required = requiredInputs(mapper.valueToTree(services));
        var generatedAuthority = new TreeSet<String>();
        for (var role : List.of(authority.runtime(), authority.connector())) role.forEach((name, value) -> {
            if (value.startsWith("${secret:")) generatedAuthority.add(name);
        });
        generatedAuthority.retainAll(required);
        required.removeAll(generatedAuthority);
        try {
            files.put("compose.yaml", new YAMLMapper().writeValueAsString(Map.of("services", services,
                "volumes", embedded ? Map.of("postgres-data", Map.of(), "runtime-data", Map.of(), "document-uploads", Map.of())
                    : Map.of("postgres-data", Map.of(), "runtime-data", Map.of(), "connector-data", Map.of(), "document-uploads", Map.of()))));
            var template = new StringBuilder("# Customer-owned inputs only. Never use LoomAI shared provider credentials.\n"
                + "# Generated authority inputs are delivered separately in runtime-credentials.env.\n");
            for (String name : required) template.append(name).append("=\n");
            template.append("# Optional local inputs\nCUSTOMER_DOCUMENTS_DIR=./documents\n");
            OPTIONAL_LOCAL.forEach(name -> template.append(name).append("=\n"));
            files.put("local.env.example", template.toString());
            files.put("documents/.keep", "");
            files.put("documents/_uploads/.keep", "");
            files.put(".gitignore", "local.env\nruntime-credentials.env\n");
            var metadata = mapper.createObjectNode().put("contract", CustomerHostedPolicy.CONTRACT)
                .put("deploymentId", deployment.getId()).put("customerId", binding.customerId()).put("tenantId", binding.tenantId())
                .put("targetId", release.getTargetProfileId()).put("releaseId", release.getId()).put("versionId", version.getId())
                .put("publishedConfigHash", version.getConfigHash()).put("authorityFingerprint", release.getRuntimeAuthorityFingerprint())
                .put("image", image).put("fundingMode", "CUSTOMER_KEY");
            if (embedded) metadata.put("connectorPlacement", placement.name()).put("connectorContract", ConnectorPlacement.CAPABILITY);
            metadata.set("requiredLocalSecrets", mapper.valueToTree(required));
            metadata.set("authorityCredentialNames", mapper.valueToTree(generatedAuthority));
            metadata.set("excludedData", mapper.valueToTree(CustomerHostedContracts.EXCLUDED_DATA));
            if (!embedded) addSplitPlan(files, services, generatedAuthority, metadata);
            files.put("README.md", readme(release, embedded) + (files.containsKey("split-host.json") ? """

                Alternative: independent customer connector host (new installation only)
                Before starting Compose, use the verified self-installer's 'loomai connector prepare'
                with this directory, the private HTTPS connector origin and an empty output path.
                Deliver only the connector subdirectory to that host. Never start both topologies.
                """ : ""));
            files.put("proxy/nginx.conf.example", """
                # Existing customer-owned Nginx installation; not provisioned by this bundle.
                # Replace brain.customer.example and certificate paths with your registered host and local certificates.
                server {
                  listen 443 ssl;
                  server_name brain.customer.example;
                  ssl_certificate /etc/nginx/certs/fullchain.pem;
                  ssl_certificate_key /etc/nginx/certs/privkey.pem;
                  ssl_protocols TLSv1.2 TLSv1.3;
                  client_max_body_size 8m;
                  location / {
                    proxy_pass http://127.0.0.1:8097;
                    proxy_set_header Host $host;
                    proxy_set_header X-Forwarded-Proto https;
                    proxy_set_header X-Forwarded-For $remote_addr;
                    proxy_buffering off;
                    proxy_read_timeout 120s;
                  }
                }
                """);
            files.put("PRIVATE_API.md", privateApi());
            files.put("tools/check-identity.mjs", privateCheck());
            ObjectNode hashes = metadata.putObject("filesSha256");
            files.forEach((name, content) -> hashes.put(name, hash(content)));
            files.put("bundle.json", metadata.toPrettyString());
            return new PackageContents(Map.copyOf(files), List.copyOf(required));
        } catch (IOException invalid) { throw new IllegalStateException("Unable to generate customer Compose bundle.", invalid); }
    }
    // Derive the two hosts from the same reviewed service maps as the one-host bundle.
    // No customer endpoint is contacted or stored by the Platform.
    private void addSplitPlan(Map<String,String> files, Map<String,Object> services, Set<String> generated,
                              ObjectNode metadata) throws IOException {
        String routing = files.get("config/actions-routing.yml");
        if (routing == null || routing.isBlank()) return;
        JsonNode inbound;
        try {
            inbound = new YAMLMapper().readTree(routing).at("/connector/inbound-auth");
        } catch (com.fasterxml.jackson.core.JsonProcessingException unsupportedRouting) {
            // Legacy one-host exports do not depend on optional split-host eligibility.
            return;
        }
        if (!generated.containsAll(List.of("ACTIONS_CONNECTOR_API_KEY","CONNECTOR_API_KEY",
                "AI_ACTIONS_CONNECTOR_ADMIN_API_KEY","APP_ADMIN_API_KEY"))
                || !inbound.path("allow-unauthenticated").isBoolean() || inbound.path("allow-unauthenticated").booleanValue()
                || !inbound.at("/api-key/enabled").booleanValue()
                || !"${CONNECTOR_API_KEY}".equals(inbound.at("/api-key/value").textValue())
                || inbound.at("/api-key/header").asText("").isBlank()) return;
        ObjectNode original = mapper.valueToTree(services);
        ObjectNode split = mapper.createObjectNode().put("contract", "loomai-split-host-v1");
        for (String role : List.of("connector", "runtime")) {
            boolean remote = "connector".equals(role);
            ObjectNode host = split.putObject(role);
            ObjectNode compose = host.putObject("compose");
            ObjectNode volumes = compose.putObject("volumes");
            volumes.putObject("postgres-data");
            volumes.putObject(role + "-data");
            ObjectNode pair = compose.putObject("services");
            ObjectNode database = original.withObject("/postgres").deepCopy();
            ObjectNode service = original.withObject("/" + role).deepCopy();
            pair.set("postgres", database);
            pair.set(role, service);
            ObjectNode env = service.withObject("/environment");
            if (remote) {
                service.putArray("ports").add("127.0.0.1:8082:8082");
                service.putArray("volumes").add("./config:/opt/loomai/config:ro").add("connector-data:/app/data");
                // The proxy credential is also a trusted backend key. Only the published proxy may receive it.
                if (!env.path("REST_CONNECTOR_RUNTIME_PROXY_ENABLED").asBoolean(false))
                    env.remove("REST_CONNECTOR_RUNTIME_PROXY_API_KEY");
                if (!env.path("REST_CONNECTOR_CONVERSATION_CHANNEL_ENABLED").asBoolean(false))
                    env.remove(List.of("REST_CONNECTOR_CONVERSATION_CHANNEL_RUNTIME_API_KEY",
                        "REST_CONNECTOR_CONVERSATION_CHANNEL_RUNTIME_CALLBACK_SIGNING_SECRET"));
                if (!env.has("AI_FABRIC_RUNTIME_INTERNAL_BASE_URL")) env.remove("AI_FABRIC_RUNTIME_INTEGRATION_SERVICE_API_KEY");
                for (String key : List.of("REST_CONNECTOR_RUNTIME_PROXY_BASE_URL","AI_FABRIC_RUNTIME_INTERNAL_BASE_URL",
                        "REST_CONNECTOR_CONVERSATION_CHANNEL_RUNTIME_BASE_URL")) {
                    if (env.has(key)) env.put(key, input("PAIRED_RUNTIME_ORIGIN"));
                }
            } else {
                volumes.putObject("document-uploads");
                database.withObject("/environment").remove("CONNECTOR_DATABASE_PASSWORD");
                database.putArray("volumes").add("postgres-data:/var/lib/postgresql/data");
                env.put("ACTIONS_CONNECTOR_BASE_URL", input("PAIRED_CONNECTOR_ORIGIN"));
                if ("http://connector:8082".equals(env.path("AUTHZ_BASE_URL").textValue()))
                    env.put("AUTHZ_BASE_URL", input("PAIRED_CONNECTOR_ORIGIN"));
            }
            var inputs = requiredInputs(pair);
            var credentials = new TreeSet<>(inputs);
            credentials.retainAll(generated);
            inputs.removeAll(credentials);
            host.set("credentials", mapper.valueToTree(credentials));
            host.set("inputs", mapper.valueToTree(inputs));
        }
        files.put("split-host.json", split.toPrettyString());
        metadata.put("splitHostContract", "loomai-split-host-v1");
    }

    private Map<String, String> environment(List<RailwayEnvVarSummary> plan, Map<String, String> authority) {
        var env = new TreeMap<String, String>();
        plan.forEach(value -> env.put(value.key(), value.value() == null ? "" : value.value()));
        env.putAll(authority);
        var authorityNames = new HashSet<String>();
        authority.forEach((name, value) -> { if (value.startsWith("${secret:")) authorityNames.add(name); });
        env.replaceAll((name, value) -> {
            if (authorityNames.contains(name)) return "${" + name + ":?download runtime-credentials.env separately}";
            if (name.matches("AI_PROVIDERS_(OPENAI(_EMBEDDING)?|ORCHESTRATION|GENERATION|EMBEDDING)_API_KEY")) return input("OPENAI_API_KEY");
            var match = REF.matcher(value);
            var result = new StringBuilder();
            while (match.find()) {
                String ref = match.group(1);
                if (ref.startsWith("MANAGED_") || ref.equals("AI_FABRIC_RUNTIME_TRUSTED_BACKEND_API_KEY")
                    || ref.equals("AI_FABRIC_RUNTIME_PRIVATE_ASSERTION_SIGNING_KEY") || ref.equals("AI_FABRIC_RUNTIME_PUBLIC_TOKEN_SIGNING_KEY"))
                    throw CustomerHostedPolicy.conflict("CUSTOMER_HOSTED_UNMATERIALIZED_CONTROL_CREDENTIAL");
                match.appendReplacement(result, java.util.regex.Matcher.quoteReplacement(OPTIONAL_LOCAL.contains(ref) ? "${" + ref + ":-}" : input(ref)));
            }
            match.appendTail(result);
            return result.toString();
        });
        return env;
    }
    private static TreeSet<String> requiredInputs(JsonNode node) {
        var required = new TreeSet<String>();
        if (node.isTextual()) {
            var matcher = REQUIRED_INPUT.matcher(node.asText());
            while (matcher.find()) required.add(matcher.group(1));
        } else for (JsonNode child : node) required.addAll(requiredInputs(child));
        return required;
    }
    private static Map<String, Object> service(String image, Map<String, String> environment, List<String> volumes, boolean runtime) {
        var result = new LinkedHashMap<String, Object>();
        result.put("image", image); result.put("restart", "unless-stopped"); result.put("environment", environment);
        result.put("volumes", volumes); result.put("depends_on", Map.of("postgres", Map.of("condition", "service_healthy")));
        result.put("security_opt", List.of("no-new-privileges:true"));
        if (runtime && environment.containsKey(ConnectorPlacement.SELECTOR)) limits(result, "RUNTIME", "1.25", "1792m");
        else limits(result, runtime ? "RUNTIME" : "CONNECTOR", runtime ? "1.0" : "0.25", runtime ? "1g" : "768m");
        result.put("healthcheck", health(List.of("CMD-SHELL", "curl -fsS http://127.0.0.1:" + (runtime ? "8097" : "8082") + "/actuator/health/readiness >/dev/null")));
        if (runtime) result.put("ports", List.of("127.0.0.1:${RUNTIME_PORT:-8097}:8097"));
        return result;
    }
    private static Map<String, Object> health(List<String> test) {
        return Map.of("test", test, "interval", "10s", "timeout", "5s", "retries", 18, "start_period", "30s");
    }
    private static void limits(Map<String, Object> service, String role, String cpus, String memory) {
        service.put("cpus", "${" + role + "_CPUS:-" + cpus + "}");
        service.put("mem_limit", "${" + role + "_MEMORY:-" + memory + "}");
        service.put("logging", Map.of("driver", "json-file", "options", Map.of("max-size", "10m", "max-file", "3")));
    }
    private static String input(String name) { return "${" + name + ":?set customer-owned input in local.env}"; }
    private String deploymentEnvironment(DeploymentReleaseEntity release) {
        return CustomerHostedPolicy.tree(release.getProvisioningDetailsJson(), mapper).path("customerHosted").path("environment").asText();
    }
    private static String readme(DeploymentReleaseEntity release, boolean embedded) {
        return """
            # Customer-hosted Smart Brain

            This bundle contains published runtime projections, not an editable draft or a data backup.
            Generic REST actions, routing, source definitions, prompts/entities and compiled execution bundles are retained.
            Existing chats, vector indexes, business data, documents, provider keys and funded ledgers are not copied.

            1. Install Docker Engine/Desktop and Docker Compose v2 (installation qualification target: 2.19).
            2. Unzip into a private directory. Copy local.env.example to local.env and supply YOUR provider and service credentials.
               Review all source endpoint/routing definitions. Reauthorize or replace any customer service credentials locally.
               Keep dollar-containing values single-quoted in env files. Use a random alphanumeric PostgreSQL password.
            3. Separately download runtime-credentials.env from the authenticated LoomAI target page into this directory.
               These keys authorize only this target, not a funded LoomAI account. chmod 600 local.env runtime-credentials.env.
            4. Run: docker compose --env-file local.env --env-file runtime-credentials.env config --quiet
            5. Run: docker compose --env-file local.env --env-file runtime-credentials.env up -d --wait
            6. Terminate TLS on YOUR reverse proxy; proxy the registered HTTPS origin to 127.0.0.1:8097.
               proxy/nginx.conf.example is a customer-owned host proxy example; install certificates separately.
               Set RUNTIME_PORT in local.env for another loopback port. Do not expose PostgreSQL or connector admin ports.
               %s
            7. Use Verify installation in LoomAI, then explicitly bind the verified release to an Engage consumer.

            Verification checks health, published identity and signed target authority, not paid provider inference or remote attestation.
            Test a READ action, indexing/search and history persistence using your own credentials before accepting traffic.
            Source config is retained; reingestion/data migration is a separate, customer-owned operation.
            Mounted document sources use ./documents (or CUSTOMER_DOCUMENTS_DIR), read-only in /customer-documents.
            S3 inputs must belong to your account; endpoint host and versioning settings must match your source.
            No registry credentials, Docker socket, host provisioning agent, shared LLM key or usage grant is included.

            Default limits: %s,
            PostgreSQL 0.25 CPU/512 MiB. Plan at least 2 CPUs/4 GiB free host capacity plus disk and OS overhead.
            Override ROLE_CPUS, ROLE_MEMORY, RUNTIME_JAVA_OPTS or, for separate connectors, CONNECTOR_JAVA_OPTS in local.env, never exceed container memory.
            Each role rotates JSON logs at 10 MiB, retaining 3 files. Do not enable HTTP credential/payload debug logging.
            PostgreSQL initializes a separate connector role/schema only on a fresh volume; password rotation needs an explicit DB change.
            See PRIVATE_API.md for backend-only signed access and Engage binding. identity.json is nonsecret target metadata.

            Back up PostgreSQL and %s volumes plus the separately protected authority keys.
            Stop: docker compose --env-file local.env --env-file runtime-credentials.env down
            Never use down -v unless intentionally deleting local data. Existing LoomAI deployments are not affected.
            Upgrade by registering/verifying a new immutable release bundle, backing up first, then explicitly changing consumer binding.
            Roll back to the prior image/config/keys with a compatible database backup; schema downgrades are not automatic.
            Revocation stops LoomAI-connected authority/consumer access; it cannot erase a customer-controlled host or its backups.
            Offline ownership, license transfer, funded usage and privileged managed brokers are not granted by this export.
            """.formatted(
                embedded ? "Embedded: both roles share credentials and a process. Route signed callbacks to the runtime, never port 8082."
                    : "If using customer inbound connectors, configure your own TLS proxy to the connector on the Compose network.",
                embedded ? "runtime including connector 1.25 CPUs/1792 MiB (heap 768 MiB)"
                    : "runtime 1 CPU/1 GiB (heap 768 MiB), connector 0.25 CPU/768 MiB (heap 512 MiB)",
                embedded ? "runtime-data" : "runtime-data/connector-data") + "\nCanonical target: " + release.getTargetProfileId() + "\nCanonical release: " + release.getId() + "\n";
    }
    private static String privateApi() {
        return """
            # Backend-Only Access and Engage

            Never expose runtime-credentials.env, provider keys or private assertions to a browser, URL, repository or logs.
            identity.json names the exact customer/tenant/Brain/target/release and private issuer/audience for this installation.
            Caller-supplied customer/tenant headers are not trusted identity. Keep VERIFIED_CONTEXT_REQUIRED and both identity conflict flags enabled.

            Your backend can sign rpa1 assertions with the separately retrieved AI_FABRIC_RUNTIME_PRIVATE_ASSERTION_SIGNING_KEY.
            Use subjectType TRUSTED_BACKEND, authMode PRIVATE_RUNTIME_BACKEND_MEDIATED, callerType TRUSTED_BACKEND,
            a short expiry (at most 60 seconds recommended), exact identity.json IDs/issuer/audience and least-privilege scopes.
            Send the assertion in X-AIFABRIC-RUNTIME-AUTHORIZATION: Bearer ..., and the target trusted key in
            X-AIFABRIC-RUNTIME-API-KEY. Never pass either through query strings. The included check sends only a read-only GET.

            Optional local operator check with Node 20.6+ (no key or assertion is printed):
            node --env-file=runtime-credentials.env tools/check-identity.mjs
            The script uses the registered origin; production TLS validation remains enabled. Do not disable certificate checks.
            Application backends should use chat:query, chat:suggestions, chat:conversations and chat:messages only as required.
            Do not grant runtime administration to public users. Inference uses your local provider credentials, not a LoomAI balance.

            After Verify installation succeeds in LoomAI, open the customer's Engage consumer installation and explicitly bind
            this Brain + target + release using the existing revision-checked consumer-binding flow. No consumer is rebound automatically.
            Use that consumer's generated Engage embed configuration and approved origin. Custom domains require your own DNS/TLS.
            Anonymous bootstrap works only if the published security policy permits it and the reviewed origin matches; otherwise use your own
            authenticated backend or published identity broker. Never embed private authority keys to bypass a policy denial.

            Revoking a LoomAI authority or removing consumer access blocks connected issuance/binding. It cannot revoke root access to a
            customer-owned host, destroy copied data or recover keys from their backups. Ownership/license handover is a separate reviewed process.
            """;
    }
    private static String privateCheck() {
        return """
            import {readFile} from 'node:fs/promises';
            import {createHmac, randomUUID} from 'node:crypto';
            const identity = JSON.parse(await readFile(new URL('../identity.json', import.meta.url), 'utf8'));
            const key = process.env.AI_FABRIC_RUNTIME_PRIVATE_ASSERTION_SIGNING_KEY;
            const apiKey = process.env.AI_FABRIC_RUNTIME_TRUSTED_BACKEND_API_KEY;
            if (!key || !apiKey) throw new Error('Separately retrieved target credentials are required.');
            const sub = `customer-check-${randomUUID()}`;
            const payload = Buffer.from(JSON.stringify({sub, subjectType:'TRUSTED_BACKEND', authMode:'PRIVATE_RUNTIME_BACKEND_MEDIATED',
              callerType:'TRUSTED_BACKEND', sessionId:sub, deploymentId:identity.deploymentId, customerId:identity.customerId,
              tenantId:identity.tenantId, iss:identity.privateIssuer, aud:identity.privateAudience,
              exp:new Date(Date.now()+60000).toISOString(), scopes:['chat:query']})).toString('base64url');
            const signature = createHmac('sha256', key).update(payload).digest('base64url');
            const response = await fetch(`${identity.runtimeBaseUrl}/api/chat/me/auth-context`, {redirect:'error',
              signal:AbortSignal.timeout(10000), headers:{'X-AIFABRIC-RUNTIME-API-KEY':apiKey,
                'X-AIFABRIC-RUNTIME-AUTHORIZATION':`Bearer rpa1.${payload}.${signature}`}});
            if (!response.ok) throw new Error(`Identity check failed with HTTP ${response.status}.`);
            const result = await response.json();
            if (result.subjectId !== sub || result.customerId !== identity.customerId || result.tenantId !== identity.tenantId
              || result.deploymentId !== identity.deploymentId || result.issuer !== identity.privateIssuer)
              throw new Error('Installed target identity did not match.');
            process.stdout.write('Target identity verified; no inference invoked.\\n');
            """;
    }
    static String hash(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (Exception invalid) { throw new IllegalStateException(invalid); }
    }
    public record PackageContents(Map<String, String> files, List<String> requiredLocalSecrets) {
        public byte[] zip() {
            try (var bytes = new ByteArrayOutputStream(); var zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
                for (var file : new TreeMap<>(files).entrySet()) {
                    var entry = new ZipEntry(file.getKey()); entry.setTime(0); zip.putNextEntry(entry);
                    zip.write(file.getValue().getBytes(StandardCharsets.UTF_8)); zip.closeEntry();
                }
                zip.finish(); return bytes.toByteArray();
            } catch (IOException invalid) { throw new IllegalStateException(invalid); }
        }
    }
}
