package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.config.*;
import com.ai.fabric.platform.backend.deployment.authority.*;
import com.ai.fabric.platform.backend.deployment.customerhosted.*;
import com.ai.fabric.platform.backend.deployment.entity.*;
import com.ai.fabric.platform.backend.deployment.model.*;
import com.ai.fabric.platform.backend.deployment.specialist.SpecialistAssistanceCompiler;
import com.ai.fabric.platform.backend.deployment.specialist.SpecialistAssistanceFixtures;
import com.ai.fabric.platform.backend.deployment.tasks.*;
import com.ai.fabric.platform.backend.secret.service.PlatformSecretService;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class CustomerHostedMaterializationTest {
    final ObjectMapper mapper = new ObjectMapper();
    final PlatformSecretService secrets = mock(PlatformSecretService.class);
    final DeploymentArtifactService artifacts = mock(DeploymentArtifactService.class);
    final RailwayProvisioningPlanService plans = new RailwayProvisioningPlanService(properties(),
        new PlatformDeliveryProperties("https://global-platform-canary.example", true, Duration.ofDays(1)),
        artifacts, new DeploymentSourceResolver(properties()), secrets, mapper);

    @Test void independentHostReusesPinnedPlanAndRestrictsCredentials() throws Exception {
        var version = version();
        assertThat(materialize(deployment(),version).files()).doesNotContainKey("split-host.json");
        version.setKnowledgeSourceConfigJson("""
            {"sources":[{"id":"catalogue","entityType":"document","adapterType":"deployment-private-vector","baseUrl":"https://data.customer.example"}]}
            """);
        version.setRoutingArtifactYaml("""
            connector:
              inbound-auth:
                allow-unauthenticated: false
                api-key:
                  enabled: true
                  header: X-AIFABRIC-API-KEY
                  value: '${CONNECTOR_API_KEY}'
              upstream:
                base-url: http://127.0.0.1:17991
            actions:
              crm_read:
                method: GET
                path: /catalogue
                headers:
                  X-Customer-Token: '${CUSTOMER_CRM_TOKEN}'
            """);
        var bundle = materialize(deployment(),version);
        var split = mapper.readTree(bundle.files().get("split-host.json"));
        var connector = split.at("/connector/compose/services");
        var runtime = split.at("/runtime/compose/services");
        assertThat(connector.size()).isEqualTo(2);
        assertThat(runtime.size()).isEqualTo(2);
        assertThat(connector.at("/connector/image")).isEqualTo(runtime.at("/runtime/image"));
        assertThat(connector.at("/connector/ports/0").textValue()).isEqualTo("127.0.0.1:8082:8082");
        assertThat(connector.toString()).doesNotContain("OPENAI","PRIVATE_ASSERTION","PUBLIC_TOKEN","http://runtime:");
        assertThat(split.at("/connector/credentials").toString()).contains("APP_ADMIN_API_KEY","CONNECTOR_API_KEY")
            .doesNotContain("CONVERSATION_CHANNEL_RUNTIME_API_KEY");
        assertThat(split.at("/connector/inputs").toString()).contains("CUSTOMER_CRM_TOKEN");
        assertThat(runtime.at("/runtime/environment/AUTHZ_BASE_URL").textValue()).contains("CUSTOMER_AUTHZ_BASE_URL");
        assertThat(runtime.at("/runtime/environment/ACTIONS_CONNECTOR_BASE_URL").textValue()).contains("PAIRED_CONNECTOR_ORIGIN");
        assertThat(runtime.at("/postgres/environment").has("CONNECTOR_DATABASE_PASSWORD")).isFalse();
        assertThat(mapper.readTree(bundle.files().get("bundle.json")).at("/filesSha256/split-host.json").textValue()).hasSize(64);
        if (System.getProperty("loomai.splitFixture") != null) {
            java.nio.file.Files.write(java.nio.file.Path.of(System.getProperty("loomai.splitFixture")),
                bundle.zip(), java.nio.file.StandardOpenOption.CREATE_NEW);
        }
        version.setRoutingArtifactYaml(version.getRoutingArtifactYaml().replace("allow-unauthenticated: false","allow-unauthenticated: true"));
        assertThat(materialize(deployment(),version).files()).doesNotContainKey("split-host.json");
        verifyNoInteractions(secrets,artifacts);
    }

    @Test void retainsRestSourcesAndPublishedProjectionsWithoutReadingAnyPlatformSecrets() throws Exception {
        var deployment = deployment(); var version = version();
        var result = materialize(deployment, version);
        assertThat(result.files().get("config/ai-actions.yml")).isEqualTo(version.getActionsArtifactYaml());
        assertThat(result.files().get("config/actions-routing.yml")).isEqualTo(version.getRoutingArtifactYaml());
        assertThat(result.files().get("config/ai-entity-config.yml")).isEqualTo(version.getEntityArtifactYaml());
        assertThat(result.files().get("config/ai-prompt-config.json")).isEqualTo(version.getPromptConfigJson());
        assertThat(result.files().get("config/ai-knowledge-source-config.json")).isEqualTo(version.getKnowledgeSourceConfigJson());
        var compose = new YAMLMapper().readTree(result.files().get("compose.yaml"));
        var runtime = compose.at("/services/runtime/environment");
        var connector = compose.at("/services/connector/environment");
        assertThat(runtime.path("ACTIONS_CONNECTOR_BASE_URL").asText()).isEqualTo("http://connector:8082");
        assertThat(runtime.path("LOOMAI_PROVIDER_BUDGET_ENABLED").asText()).isEqualTo("false");
        assertThat(runtime.path("AI_FABRIC_RUNTIME_AUTH_ACCEPTED_ISSUERS").asText()).isEqualTo("external-private-issuer");
        assertThat(runtime.path("AI_PROVIDERS_OPENAI_API_KEY").asText()).contains("${OPENAI_API_KEY:?");
        assertThat(runtime.path("AI_FABRIC_RUNTIME_PRIVATE_ASSERTION_SIGNING_KEY").asText()).contains("download runtime-credentials.env separately");
        assertThat(connector.path("CUSTOMER_CRM_TOKEN").asText()).contains("${CUSTOMER_CRM_TOKEN:?");
        assertThat(connector.has("OPENAI_API_KEY")).isFalse();
        assertThat(connector.path("REST_CONNECTOR_JDBC_USERNAME").asText()).isEqualTo("brain_connector");
        assertThat(connector.path("REST_CONNECTOR_DATABASE_ROLE").asText()).isEmpty();
        assertThat(result.requiredLocalSecrets()).contains("OPENAI_API_KEY", "POSTGRES_PASSWORD", "CONNECTOR_DATABASE_PASSWORD", "CUSTOMER_CRM_TOKEN", "CUSTOMER_AUTHZ_BASE_URL");
        String all = String.join("\n", result.files().values());
        assertThat(all).doesNotContain("global-platform-canary", "source-runtime-canary", "source-connector-canary", "source-private-issuer-canary",
            "source-public-issuer-canary", "source-authz-canary", "global-provider-canary", "global-admin-canary", "global-s3-canary",
            "TEAM_AUTHORIZED", "docker.sock", "${secret:");
        assertThat(result.files()).doesNotContainKey("runtime-credentials.env");
        assertThat(result.zip()).isEqualTo(result.zip());
        assertThat(deployment.getRuntimeBaseUrl()).isEqualTo("https://source-runtime-canary.example");
        verifyNoInteractions(secrets, artifacts);
    }

    @Test void limitsEveryRoleAndIncludesOnlyPrivatePublishedPorts() throws Exception {
        var result = materialize(deployment(), version());
        var compose = new YAMLMapper().readTree(result.files().get("compose.yaml"));
        for (String name : List.of("runtime", "connector", "postgres")) {
            var role = compose.path("services").path(name);
            assertThat(role.path("cpus").asText()).isNotBlank();
            assertThat(role.path("mem_limit").asText()).isNotBlank();
            assertThat(role.at("/logging/options/max-size").asText()).isEqualTo("10m");
            assertThat(role.at("/logging/options/max-file").asText()).isEqualTo("3");
            assertThat(role.has("privileged")).isFalse();
            assertThat(role.has("entrypoint")).isFalse();
        }
        assertThat(compose.at("/services/runtime/ports/0").asText()).startsWith("127.0.0.1:");
        assertThat(compose.at("/services/connector").has("ports")).isFalse();
        assertThat(compose.at("/services/postgres").has("ports")).isFalse();
        assertThat(compose.at("/services/runtime/environment/JAVA_OPTS").asText()).contains("-Xmx768m");
        assertThat(compose.at("/services/connector/environment/JAVA_OPTS").asText()).contains("-Xmx512m");
        assertThat(result.files()).containsKeys("identity.json", "PRIVATE_API.md", "tools/check-identity.mjs", "proxy/nginx.conf.example", "postgres-init/10-connector.sql")
            .doesNotContainKey("postgres-init/10-connector.sh");
    }

    @Test void defaultRemoteAuthorizationUsesTheLocalConnectorWithoutRequestingAnExternalControlUrl() throws Exception {
        var version=version(); version.setSecurityConfigJson("{\"authzMode\":\"REMOTE_HTTP\"}");
        var result=materialize(deployment(),version);
        var compose=new YAMLMapper().readTree(result.files().get("compose.yaml"));
        assertThat(compose.at("/services/runtime/environment/AUTHZ_BASE_URL").asText()).isEqualTo("http://connector:8082");
        assertThat(result.requiredLocalSecrets()).doesNotContain("CUSTOMER_AUTHZ_BASE_URL");
        verifyNoInteractions(secrets,artifacts);
    }

    @Test void retainsCompiledTaskAndSpecialistBundlesWithoutArtifactDeliveryCredentials() throws Exception {
        var version = version();
        var behavior = new ManagedTaskCompiler(mapper).compileBehavior(ManagedTaskFixtures.behavior(mapper), null);
        version.setBehaviorConfigJson(behavior.toString());
        var plan = plans.buildCustomerHostedPlan(deployment(), version);
        var env = env(plan.services().runtime().env());
        assertThat(Base64.getDecoder().decode(env.get("LOOMAI_MANAGED_TASKS_BUNDLE_BASE64")))
            .isEqualTo(mapper.writeValueAsBytes(behavior.at("/managedTasks/compiled")));
        var specialist = new SpecialistAssistanceCompiler(mapper).compileBehavior(SpecialistAssistanceFixtures.behavior(mapper), SpecialistAssistanceFixtures.authority());
        version.setBehaviorConfigJson(specialist.toString());
        env = env(plans.buildCustomerHostedPlan(deployment(), version).services().runtime().env());
        assertThat(env.get("LOOMAI_SPECIALIST_ASSISTANCE_BUNDLE_URL")).isEmpty();
        assertThat(Base64.getDecoder().decode(env.get("LOOMAI_SPECIALIST_ASSISTANCE_BUNDLE_BASE64")))
            .isEqualTo(mapper.writeValueAsBytes(specialist.at("/specialistAssistance/compiled")));
        verifyNoInteractions(secrets, artifacts);
    }

    @Test void blocksOnlyActualPrivilegedDependenciesAndInlineCredentialMaterial() {
        var version = version();
        assertThat(CustomerHostedPolicy.blockers(version, mapper)).isEmpty();
        version.setActionsConfigJson("{\"actions\":[{\"name\":\"tool\",\"adapterType\":\"mcp-tool\"}]}");
        assertThat(CustomerHostedPolicy.blockers(version, mapper)).extracting(CustomerHostedContracts.Blocker::code).contains("MANAGED_MCP_NOT_PORTABLE");
        version.setActionsConfigJson("{\"actions\":[{\"name\":\"customer_read\",\"platformBrokerRef\":\"internal-authoring\"}]}");
        assertThat(CustomerHostedPolicy.blockers(version, mapper)).extracting(CustomerHostedContracts.Blocker::code).contains("PRIVILEGED_PLATFORM_DEPENDENCY");
        version.setActionsConfigJson("{\"actions\":[]}"); version.setRoutingConfigJson("{\"headers\":{\"Authorization\":\"Bearer actual-key-canary\"}}");
        assertThat(CustomerHostedPolicy.blockers(version, mapper)).extracting(CustomerHostedContracts.Blocker::code).contains("INLINE_CREDENTIAL_NOT_EXPORTABLE");
    }

    @Test void documentationMentionsAndActionInputSchemaAreNotPrivilegedExecutionDependencies() {
        var version=version();
        version.setPromptConfigJson("{\"system\":\"authoring_ is an example prefix; explain .railway.internal DNS only as documentation.\"}");
        version.setActionsConfigJson("{\"actions\":[{\"name\":\"authoring_get_context\",\"adapterType\":\"rest\",\"inputSchema\":{\"properties\":{\"mcp\":{\"type\":\"object\"}}}}]}");
        assertThat(CustomerHostedPolicy.blockers(version,mapper)).isEmpty();
        version.setRoutingConfigJson("{\"actions\":{\"read\":{\"url\":\"http://control.railway.internal\"}}}");
        assertThat(CustomerHostedPolicy.blockers(version,mapper)).extracting(CustomerHostedContracts.Blocker::code).contains("PRIVILEGED_PLATFORM_DEPENDENCY");
    }

    @Test void customerRequirementsComeOnlyFromFinalComposeAndNeverFromGeneratedOrDiscardedRefs() throws Exception {
        var version=version();
        version.setSecurityConfigJson("{\"authzMode\":\"REMOTE_HTTP\",\"connectorApiKeySecretRef\":\"${CONNECTOR_API_KEY}\"}");
        version.setMarketplaceDatasetConfigJson("{\"datasets\":[{\"datasetId\":\"customer-sync\",\"ingestionMode\":\"EXTERNAL_SYNC_HTTP\"}]}");
        var result=materialize(deployment(),version);
        var metadata=mapper.readTree(result.files().get("bundle.json"));
        var authorityNames=new TreeSet<String>(); metadata.path("authorityCredentialNames").forEach(value -> authorityNames.add(value.asText()));
        var declared=new TreeSet<String>();
        var pattern=java.util.regex.Pattern.compile("\\$\\{([A-Z][A-Z0-9_]{1,127}):\\?[^}]*}");
        var compose=new YAMLMapper().readTree(result.files().get("compose.yaml"));
        for (var role:compose.path("services")) for(var value:role.path("environment")) {
            var matcher=pattern.matcher(value.asText()); while(matcher.find()) declared.add(matcher.group(1));
        }
        var customerInputs=new TreeSet<>(declared); customerInputs.removeAll(authorityNames);
        assertThat(result.requiredLocalSecrets()).containsExactlyElementsOf(customerInputs);
        assertThat(result.requiredLocalSecrets()).contains("CONNECTOR_DATABASE_PASSWORD","POSTGRES_PASSWORD","OPENAI_API_KEY","CUSTOMER_CRM_TOKEN");
        assertThat(result.requiredLocalSecrets()).doesNotContain("CONNECTOR_API_KEY","APP_ADMIN_API_KEY","REST_CONNECTOR_JDBC_PASSWORD",
            "AI_FABRIC_RUNTIME_PRIVATE_ASSERTION_SIGNING_KEY","CUSTOMER_AUTHZ_BASE_URL");
        assertThat(authorityNames).contains("CONNECTOR_API_KEY","APP_ADMIN_API_KEY","AI_FABRIC_RUNTIME_PRIVATE_ASSERTION_SIGNING_KEY")
            .doesNotContain("REST_CONNECTOR_JDBC_PASSWORD");
        var templateInputs=result.files().get("local.env.example").lines().filter(line -> !line.startsWith("#") && line.contains("="))
            .map(line -> line.substring(0,line.indexOf('='))).collect(Collectors.toSet());
        assertThat(templateInputs).containsAll(customerInputs).doesNotContainAnyElementsOf(authorityNames);
        assertThat(result.files().get("postgres-init/10-connector.sql"))
            .contains("\\set ON_ERROR_STOP on", "\\getenv connector_password CONNECTOR_DATABASE_PASSWORD",
                "CREATE ROLE brain_connector LOGIN PASSWORD :'connector_password';",
                "CREATE SCHEMA integration_connector AUTHORIZATION brain_connector;")
            .doesNotContain("POSTGRES_PASSWORD", "#!/", "psql --");
        assertThat(compose.at("/services/postgres/environment/POSTGRES_PASSWORD").asText()).contains("${POSTGRES_PASSWORD:?");
        assertThat(compose.at("/services/postgres/environment/CONNECTOR_DATABASE_PASSWORD").asText()).contains("${CONNECTOR_DATABASE_PASSWORD:?");
        assertThat(compose.at("/services/connector/environment/REST_CONNECTOR_JDBC_PASSWORD").asText()).contains("${CONNECTOR_DATABASE_PASSWORD:?")
            .isNotEqualTo(compose.at("/services/postgres/environment/POSTGRES_PASSWORD").asText());
    }

    @Test void checksumsCoverEveryNonBundleFileIncludingOperatorGuidesAndHelper() throws Exception {
        var result=materialize(deployment(),version());
        var hashes=mapper.readTree(result.files().get("bundle.json")).path("filesSha256");
        var expectedFiles=new TreeSet<>(result.files().keySet()); expectedFiles.remove("bundle.json");
        var actualFiles=new TreeSet<String>(); hashes.fieldNames().forEachRemaining(actualFiles::add);
        assertThat(actualFiles).containsExactlyElementsOf(expectedFiles)
            .contains("README.md","PRIVATE_API.md","tools/check-identity.mjs","proxy/nginx.conf.example","postgres-init/10-connector.sql");
        try(var zip=new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(result.zip()),java.nio.charset.StandardCharsets.UTF_8)) {
            for(var entry=zip.getNextEntry();entry!=null;entry=zip.getNextEntry()) {
                byte[] bytes=zip.readAllBytes();
                if(!entry.getName().equals("bundle.json")) assertThat(hashes.path(entry.getName()).asText())
                    .isEqualTo(java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes)));
            }
        }
    }

    @Test void inlineUrlCredentialsAreBlockedOnlyAtStructuredEndpointFields() throws Exception {
        for(String value:List.of("https://credential-canary@customer.example/read","https://user:credential-canary@customer.example/read",
            "/read?apiKey=credential-canary","https://customer.example/read?%61piKey=credential-canary",
            "https://customer.example/read?X-Amz-Signature=credential-canary","https://customer.example/read?access_token=credential-canary")) {
            var version=version();
            version.setRoutingConfigJson(mapper.writeValueAsString(Map.of("actions",Map.of("authoring_customer_read",Map.of("path",value)))));
            assertThat(CustomerHostedPolicy.blockers(version,mapper)).extracting(CustomerHostedContracts.Blocker::code)
                .contains("INLINE_CREDENTIAL_NOT_EXPORTABLE");
        }
        for(String header:List.of("Authorization","x-api-key")) {
            var version=version(); version.setRoutingConfigJson(mapper.writeValueAsString(Map.of("headers",Map.of(header,"credential-canary"))));
            assertThat(CustomerHostedPolicy.blockers(version,mapper)).extracting(CustomerHostedContracts.Blocker::code).contains("INLINE_CREDENTIAL_NOT_EXPORTABLE");
        }
        var version=version();
        version.setActionsConfigJson("{\"actions\":[{\"name\":\"authoring_customer_read\",\"adapterType\":\"rest\"}]}");
        version.setRoutingConfigJson("{\"actions\":{\"authoring_customer_read\":{\"url\":\"https://customer.example/read?page=1&sort=name&apiKey=${CUSTOMER_API_KEY}\",\"headers\":{\"Authorization\":\"Bearer ${CUSTOMER_API_KEY}\",\"x-api-key\":\"${CUSTOMER_API_KEY}\"}}}}");
        version.setKnowledgeSourceConfigJson("{\"sources\":[{\"baseUrl\":\"https://data.customer.example/read?category=workshop&limit=10\"}]}");
        version.setPromptConfigJson("{\"system\":\"Documentation example: https://example@customer.example/read?apiKey=example\"}");
        assertThat(CustomerHostedPolicy.blockers(version,mapper)).isEmpty();
        version.setKnowledgeSourceConfigJson("{\"sources\":[{\"baseUrl\":\"https://data.customer.example/read?apiKey=credential-canary\"}]}");
        assertThat(CustomerHostedPolicy.blockers(version,mapper)).extracting(CustomerHostedContracts.Blocker::code).contains("INLINE_CREDENTIAL_NOT_EXPORTABLE");
    }

    @Test void customerDocumentConfigBecomesLocalS3InputsWithoutLookingUpTheSourceBinding() throws Exception {
        var version = version();
        version.setMarketplaceDatasetConfigJson("""
            {"datasets":[{"datasetId":"documents","handleRef":"customer/documents","ingestionMode":"EXTERNAL_DOCUMENT_STORAGE",
             "sourceConnector":{"bindingRef":"source-document-binding","connectorType":"S3_COMPATIBLE_OBJECT_STORAGE"},
             "documentPolicy":{"maxSourceBytes":1048576,"maxSources":10,"maxTotalIndexedBytes":10485760,"maxChunksPerSource":50,
              "maxChunkCharacters":1000,"maxTotalCharacters":100000,"previewMaxChunks":3,"previewMaxCharactersPerChunk":500,
              "evidenceRetentionDays":30,"commandRetentionDays":30,"retentionBatchSize":100,
              "allowedExtensions":["txt"],"allowedMediaTypes":["text/plain"],"jsonContentKeys":["text"],"allowedMetadataKeys":["title"]}}]}
            """);
        var result = materialize(deployment(), version);
        assertThat(result.files().get("config/ai-marketplace-dataset-config.json")).isEqualTo(version.getMarketplaceDatasetConfigJson());
        assertThat(result.requiredLocalSecrets()).contains("CUSTOMER_DOCUMENTS_S3_ENDPOINT", "CUSTOMER_DOCUMENTS_S3_ACCESS_KEY", "CUSTOMER_DOCUMENTS_S3_SECRET_KEY");
        assertThat(result.files().get("compose.yaml")).contains("CUSTOMER_DOCUMENTS_S3_ALLOWED_ENDPOINT_HOST");
        verifyNoInteractions(secrets, artifacts);
    }

    CustomerHostedBundlePackager.PackageContents materialize(DeploymentEntity deployment, DeploymentVersionEntity version) {
        var release = new DeploymentReleaseEntity(); release.setId("release-external"); release.setTargetProfileId("target-external");
        release.setRuntimeAuthorityFingerprint("authority-fingerprint"); release.setProvisioningDetailsJson("{\"runtimeBaseUrl\":\"https://brain.customer.example\",\"customerHosted\":{\"environment\":\"staging\"}}");
        var source = new DeploymentSourceArtifactEntity(); source.setId("image"); source.setImageRepository("ghcr.io/example/runtime");
        source.setImageDigest("sha256:" + "a".repeat(64)); source.setCapabilityManifestHash("b".repeat(64));
        var binding = new RuntimeAuthorityBinding("customer", "tenant", deployment.getId(), release.getTargetProfileId(), version.getId(), version.getConfigHash(),
            1, "external-private-issuer", "external-private-audience", "external-public-issuer", "external-public-audience", false, false, List.of("https://customer.example"), Map.of());
        var runtime = new LinkedHashMap<String,String>(); var connector = new LinkedHashMap<String,String>();
        for (var purpose : RuntimeAuthorityPurpose.values()) {
            purpose.runtimeEnvironmentNames().forEach(name -> runtime.put(name, "${secret:TARGET_ONLY_" + purpose.name() + "}"));
            purpose.connectorEnvironmentNames().forEach(name -> connector.put(name, "${secret:TARGET_ONLY_" + purpose.name() + "}"));
        }
        runtime.put("AI_FABRIC_RUNTIME_AUTH_ACCEPTED_ISSUERS", binding.privateIssuer());
        runtime.put("AI_FABRIC_RUNTIME_AUTH_ACCEPTED_AUDIENCES", binding.privateAudience());
        runtime.put("AI_FABRIC_RUNTIME_PUBLIC_TOKEN_ISSUER", binding.publicIssuer());
        runtime.put("AI_FABRIC_RUNTIME_PUBLIC_TOKEN_ACCEPTED_ISSUERS", binding.publicIssuer());
        runtime.put("AI_FABRIC_RUNTIME_PUBLIC_TOKEN_ACCEPTED_AUDIENCES", binding.publicAudience());
        runtime.put("AI_FABRIC_RUNTIME_PUBLIC_TOKEN_DEFAULT_AUDIENCE", binding.publicAudience());
        return new CustomerHostedBundlePackager(plans, mapper).materialize(deployment, version, release, source, binding, new RuntimeAuthorityBinding.EnvironmentPlan(runtime, connector));
    }
    Map<String,String> env(List<RailwayEnvVarSummary> env) { return env.stream().collect(Collectors.toMap(RailwayEnvVarSummary::key, RailwayEnvVarSummary::value, (a,b)->b)); }
    static PlatformProvisioningProperties properties() {
        return new PlatformProvisioningProperties("RAILWAY_API", "https://provider.example", "global-admin-canary", "example/runtime", "main", "staging", "workspace",
            "runtime", "runtime/Dockerfile", "connector", "connector/Dockerfile", "runtime", "connector", 32, "https://global-cors.example", "", true, false, 60000,
            Duration.ofSeconds(5), Duration.ofMinutes(10));
    }
    static DeploymentEntity deployment() {
        var d = new DeploymentEntity(); d.setId("brain"); d.setCustomerId("customer"); d.setTenantId("tenant"); d.setName("Configured Brain");
        d.setEnvironmentName("staging"); d.setTemplateId("template"); d.setStatus("ACTIVE");
        d.setRuntimeBaseUrl("https://source-runtime-canary.example"); d.setConnectorBaseUrl("https://source-connector-canary.example"); return d;
    }
    static DeploymentVersionEntity version() {
        var v = new DeploymentVersionEntity(); v.setId("version"); v.setDeploymentId("brain"); v.setVersionLabel("v1"); v.setStatus("PUBLISHED");
        v.setConfigHash("config-hash"); v.setAiFabricFrameworkVersion("0.8.72"); v.setEntityConfigContractVersion("AI_ENTITY_CONFIG_V0_4");
        v.setActionsConfigJson("{\"actions\":[{\"name\":\"crm_read\",\"adapterType\":\"rest\",\"accessMode\":\"READ\"}]}");
        v.setRoutingConfigJson("{\"actions\":{\"crm_read\":{\"url\":\"https://crm.customer.example/read\",\"headers\":{\"X-Customer-Token\":\"${CUSTOMER_CRM_TOKEN}\"}}}}");
        v.setEntityConfigJson("{\"ai-config\":{\"vector-dimensions\":512},\"ai-entities\":{\"document\":{}}}");
        v.setProviderConfigJson("{\"llmProvider\":\"openai\",\"embeddingProvider\":\"openai\",\"vectorStrategy\":\"lucene\"}");
        v.setSecurityConfigJson("{\"authzMode\":\"REMOTE_HTTP\",\"authzBaseUrl\":\"https://source-authz-canary.example\",\"privateRuntimeAcceptedIssuers\":\"source-private-issuer-canary\",\"publicRuntimeTokenIssuer\":\"source-public-issuer-canary\"}");
        v.setBehaviorConfigJson("{\"type\":\"CONVERSATIONAL\",\"schemaVersion\":\"loomai-deployment-behavior-v1\",\"contractVersion\":1,\"executionExtensions\":[]}");
        v.setCompositionProvenanceJson("{\"compositionHash\":\"composition-hash\"}"); v.setPromptConfigJson("{\"system\":\"Use the customer catalogue.\"}");
        v.setKnowledgeSourceConfigJson("{\"sources\":[{\"id\":\"catalogue\",\"baseUrl\":\"https://data.customer.example\"}]}");
        v.setShellConfigJson("{}"); v.setMarketplaceDatasetConfigJson("{\"datasets\":[]}");
        v.setActionsArtifactYaml("actions:\n  - name: crm_read\n    accessMode: READ\n");
        v.setEntityArtifactYaml("ai-config:\n  vector-dimensions: 512\n");
        v.setRoutingArtifactYaml("actions:\n  crm_read:\n    url: https://crm.customer.example/read\n    headers:\n      X-Customer-Token: '${CUSTOMER_CRM_TOKEN}'\n");
        v.setManifestJson("{\"entityConfigHash\":\"entity-hash\",\"compositionHash\":\"composition-hash\",\"securityConfig\":{\"privateRuntimeAcceptedIssuers\":\"source-private-issuer-canary\",\"publicRuntimeTokenIssuer\":\"source-public-issuer-canary\",\"authzBaseUrl\":\"https://source-authz-canary.example\"}}"); return v;
    }
}
