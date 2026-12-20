package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.aiworkspace.service.AIWorkspaceRouteStore;
import com.ai.fabric.platform.backend.audit.service.PlatformAuditService;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentTargetProfileEntity;
import com.ai.fabric.platform.backend.deployment.model.DeploymentProviderType;
import com.ai.fabric.platform.backend.deployment.service.SharedServiceTransferPolicy.Product;
import com.ai.fabric.platform.backend.deployment.web.SharedServiceTransferController;
import com.ai.fabric.platform.backend.security.PlatformPrincipal;
import com.ai.fabric.platform.backend.security.PlatformRole;
import com.ai.fabric.platform.backend.shopify.service.ShopifyStoreCredentialService;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.web.server.ResponseStatusException;

import java.net.InetSocketAddress;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static com.ai.fabric.platform.backend.deployment.service.SharedServiceTransfer.Step.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SharedServiceTransferTest {
    private static final String ACCESS_REF = ShopifyStoreCredentialService.accessTokenSecretRef("shop.example.test");
    private static final String STORE_SETTINGS = """
        {"credentials":{"accessTokenSecretRef":"%s","status":"READY","expiring":false,"scopesText":"read_products"},
         "billingState":{"tierKey":"STARTER","status":"ACTIVE"},
         "packageState":{"tierKey":"STARTER","packageKey":"retail"},"webhook":{"enabled":true}}
        """.formatted(ACCESS_REF);
    private PlatformManagedServiceOwnershipFixture f;
    private final DeploymentTargetProfileEntity source = new DeploymentTargetProfileEntity();
    private final PlatformAuditService audit = mock(PlatformAuditService.class);
    private final CoolifyTargetProfileConfig config = new CoolifyTargetProfileConfig("https://old.example.test","project","staging",
        "environment","server","destination","example.test",null,1,10,false,true,"8080","/health","8080");
    private final CoolifyConnection legacy = new CoolifyConnection(config.baseUrl(),"synthetic-legacy",config);
    private SharedServiceTransfer transfer;
    private SharedServiceTransferPolicy policy;
    private AIWorkspaceRouteStore routes;
    private String domains;
    private CoolifyApplicationSummary original;

    private void signIn(String name, PlatformRole role) {
        var principal = new PlatformPrincipal(name,role,"Test","test");
        SecurityContextHolder.getContext().setAuthentication(
            UsernamePasswordAuthenticationToken.authenticated(principal,null,List.of()));
    }

    @BeforeEach void setup() {
        signIn("operator", PlatformRole.PLATFORM_ADMIN);
        // Optional isolated local PostgreSQL; no arbitrary connection string or existing schema.
        int port = Integer.getInteger("transfer.test.port",0);
        if (port == 0) {
            f = new PlatformManagedServiceOwnershipFixture();
        } else {
            var db = new DriverManagerDataSource("jdbc:postgresql://127.0.0.1:"+port+"/transfer_test",
                "transfer_test", System.getenv("TRANSFER_TEST_PASSWORD"));
            String schema = "test_"+UUID.randomUUID().toString().replace("-","");
            new org.springframework.jdbc.core.JdbcTemplate(db).execute("CREATE SCHEMA "+schema);
            db.setSchema(schema);
            f = new PlatformManagedServiceOwnershipFixture(db);
        }
        for (String column: List.of("deployment_id","health_path","service_root","dockerfile_path"))
            f.jdbc.execute("ALTER TABLE platform_managed_product_services ADD "+column+" VARCHAR");
        f.jdbc.execute("ALTER TABLE platform_managed_product_services ADD updated_at TIMESTAMP");
        f.jdbc.execute("ALTER TABLE platform_managed_product_services ADD deployment_mode VARCHAR DEFAULT 'SHARED_PLATFORM_SERVICE'");
        f.jdbc.execute("CREATE TABLE platform_audit_events(action VARCHAR,target_type VARCHAR,target_id VARCHAR,details_json TEXT)");
        f.jdbc.execute("CREATE TABLE shopify_store_provisioning_jobs(id VARCHAR,status VARCHAR,lease_owner VARCHAR)");
        f.jdbc.execute("""
            CREATE TABLE shopify_store_connections(id VARCHAR,shop_domain VARCHAR,product_service_id VARCHAR,
              customer_id VARCHAR,deployment_id VARCHAR,consumer_id VARCHAR,install_status VARCHAR,sync_status VARCHAR,
              onboarding_status VARCHAR,widget_status VARCHAR,source_readiness_status VARCHAR,details_json TEXT)
            """);
        doAnswer(call -> {
            f.jdbc.update("INSERT INTO platform_audit_events VALUES(?,?,?,?)",call.getArgument(0),call.getArgument(1),
                call.getArgument(2),f.mapper.writeValueAsString(call.getArgument(3,Object.class)));
            return null;
        }).when(audit).record(anyString(),anyString(),anyString(),anyMap());

        f.target.setCredentialRefId("new-credential");
        f.jdbc.update("UPDATE deployment_target_profiles SET credential_ref_id='new-credential'");
        source.setId("old-target"); source.setProviderType(DeploymentProviderType.COOLIFY); source.setActive(true);
        source.setPlatformServicesAllowed(true); source.setEnvironmentName("staging"); source.setSourceStrategy("GIT_SOURCE");
        source.setProviderConfigJson("{}"); source.setResourceDefaultsJson("{}"); source.setNetworkPolicyJson("{}");
        source.setCredentialRefId("old-credential");
        f.jdbc.update("""
            INSERT INTO deployment_target_profiles VALUES('old-target','COOLIFY',TRUE,TRUE,'{}','{}','old-credential','staging','GIT_SOURCE','{}')
            """);
        when(f.targets.findById(source.getId())).thenReturn(Optional.of(source));
        when(f.resolver.requireConnection(source)).thenReturn(legacy);
        when(f.api.listProjects(legacy)).thenAnswer(call -> f.api.listProjects(f.connection));
        when(f.api.getServer(legacy,"server")).thenAnswer(call -> f.api.getServer(f.connection,"server"));
        when(f.api.resolveDestinationPlacement(legacy,"server","destination"))
            .thenAnswer(call -> f.api.resolveDestinationPlacement(f.connection,"server","destination"));
        when(f.api.getEnvironment(legacy,"project","environment")).thenAnswer(call -> {
            var raw = f.mapper.createObjectNode().put("uuid","environment").put("id",20).put("project_id",10);
            raw.putArray("applications").addObject().put("uuid","old-app").put("name","legacy").put("environment_id",20);
            return Optional.of(new CoolifyEnvironmentSummary("environment","staging","project",null,raw));
        });
        when(f.api.getApplication(legacy,"old-app")).thenAnswer(call -> Optional.of(original));
        stubDeployment(job(false),job(true));
    }

    private ObjectNode job(boolean detail) {
        var record=f.mapper.createObjectNode().put("application_id","19").put("deployment_uuid","deployment")
            .put("status","finished").put("pull_request_id",0).put("rollback",false)
            .put("created_at","2026-01-01T10:30:10.000000Z").put("finished_at","2026-01-01T10:30:20.000000Z");
        if (detail) record.putObject("application").put("id",19).put("uuid","new-app");
        return record;
    }

    private CoolifyDeploymentSummary summary(ObjectNode record) {
        return new CoolifyDeploymentSummary(record.path("deployment_uuid").asText(),null,
            record.path("application").path("uuid").asText(null),record.path("status").asText(),null,null,
            record.path("created_at").asText(null),null,record.path("finished_at").asText(null),record);
    }

    private void stubDeployment(ObjectNode listed, ObjectNode detail) {
        doReturn(List.of(summary(listed))).when(f.api).applicationDeploymentHistory(f.connection,"new-app");
        doReturn(Optional.of(summary(detail))).when(f.api).getDeployment(f.connection,"deployment");
    }

    @AfterEach void logout() { SecurityContextHolder.clearContext(); }

    @Test void noControllerOrServiceByDefault() {
        new ApplicationContextRunner().withUserConfiguration(SharedServiceTransfer.class,SharedServiceTransferStore.class,
            SharedServiceTransferController.class).run(context -> {
                assertThat(context).hasNotFailed().doesNotHaveBean(SharedServiceTransfer.class)
                    .doesNotHaveBean(SharedServiceTransferStore.class).doesNotHaveBean(SharedServiceTransferController.class);
            });
    }

    @Test void enabledControllerBindsOnlyTheConfiguredSource() {
        configure(Product.MCP);
        new ApplicationContextRunner().withUserConfiguration(SharedServiceTransfer.class,SharedServiceTransferStore.class,
            SharedServiceTransferController.class)
            .withPropertyValues("platform.shared-transfer.enabled=true",
                "platform.shared-transfer.service-ref=mcp-execution-gateway")
            .withInitializer(context -> {
                for (var bean : List.of(f.jdbc,f.mapper,f.transactions,f.ownership,f.journal,f.services,
                        f.implementation,f.targets,f.resolver,f.api,routes,audit)) {
                    context.getBeanFactory().registerSingleton(bean.getClass().getName(),bean);
                }
            })
            .run(context -> {
                assertThat(context).hasNotFailed().hasSingleBean(SharedServiceTransferController.class);
                assertThat(context.getBean(SharedServiceTransferPolicy.class).serviceRef()).isEqualTo(policy.serviceRef());
                assertThatThrownBy(context.getBean(SharedServiceTransferController.class)::review).hasMessageContaining("409");
            });
    }

    private void configure(Product product) {
        configure(product,"a".repeat(40),"sha256:"+"b".repeat(64),"fixed.example.test");
    }

    private void configure(Product product, String commit, String digest, String fixedHost) {
        String ref = switch(product) {
            case MCP -> "mcp-execution-gateway";
            case SHOPIFY -> "shopify-bridge-prod";
            case ENGAGE -> "loomai-engage-web";
        };
        policy = new SharedServiceTransferPolicy("registry",ref,"staging","old-target","old-app","legacy","target",
            commit,digest,"review-1",null,null,null,null,null);
        when(f.services.requireService(ref)).thenAnswer(call -> f.row());
        f.jdbc.update("""
            UPDATE platform_managed_product_services SET service_ref=?, service_kind=?, status='ACTIVE',
                base_url=?,environment_scope='staging',actual_replicas=1
            """,ref,product.kind,"https://"+fixedHost);
        f.details("""
            {"providerType":"COOLIFY","targetProfileId":"old-target","coolifyApplicationUuid":"old-app",
             "aiWorkspaceManagedDomains":["stale.example.test"],"preservedSetting":true}
            """);
        domains="https://"+fixedHost;
        routes = new AIWorkspaceRouteStore(f.jdbc,f.mapper,f.transactions,audit);
        if (product==Product.ENGAGE) {
            domains += ",https://managed.example.test";
            setupRoute();
        } else {
            if (product==Product.MCP) f.jdbc.update("""
                INSERT INTO platform_managed_product_services(id,service_ref,service_kind,status,details_json,environment_scope)
                    VALUES('bridge','shopify-bridge-prod','SHOPIFY_BRIDGE_SERVICE','ACTIVE','{}','staging')
                """);
            f.jdbc.execute("CREATE TABLE platform_customers(id VARCHAR, status VARCHAR)");
            f.jdbc.update("INSERT INTO platform_customers VALUES('customer','ACTIVE')");
            f.jdbc.execute("CREATE TABLE platform_deployments(id VARCHAR, customer_id VARCHAR)");
            f.jdbc.update("INSERT INTO platform_deployments VALUES('brain','customer')");
            f.jdbc.execute("""
                CREATE TABLE platform_consumers(id VARCHAR, consumer_id VARCHAR, customer_id VARCHAR, status VARCHAR,
                    bound_deployment_id VARCHAR, bound_release_id VARCHAR, bound_target_profile_id VARCHAR, binding_revision INT)
                """);
            f.jdbc.update("INSERT INTO platform_consumers VALUES('c1','consumer','customer','ACTIVE','brain','r1','host',1)");
            // Deliberately omit secret_value: the review may not read credential material.
            f.jdbc.execute("""
                CREATE TABLE platform_secrets(name VARCHAR, deployment_id VARCHAR, target_profile_id VARCHAR,
                    managed_by_platform BOOLEAN, owner_type VARCHAR, scope_type VARCHAR, updated_at TIMESTAMP NOT NULL)
                """);
            f.jdbc.update("""
                INSERT INTO platform_secrets VALUES(?,'brain',NULL,TRUE,'PLATFORM_MANAGED','DEPLOYMENT_MANAGED',CURRENT_TIMESTAMP)
                """, ACCESS_REF);
            f.jdbc.update("""
                INSERT INTO shopify_store_connections VALUES('store','shop.example.test',?,'customer','brain','consumer',
                    'INSTALLED','SYNCED','LIVE','ENABLED','READY',?)
                """,product==Product.MCP?"bridge":"registry",STORE_SETTINGS);
        }
        original=f.image(f.app("old-app","legacy",domains,null),product.repository,policy.sourceCommit()+product.tagSuffix);
        ((ObjectNode)original.raw()).put("build_pack","dockerimage").put("ports_exposes","8080");
        doAnswer(call -> {
            f.outsideTransaction();
            f.assertPending("CREATE_PENDING");
            var request = call.getArgument(1,CoolifyCreateDockerImageApplicationRequest.class);
            assertThat(request.domains()).isNull();
            assertThat(request.imageTag()).isEqualTo("sha256-"+"b".repeat(64));
            assertThat(request.instantDeploy() || request.autogenerateDomain()).isFalse();
            var app=f.image(f.app("new-app",request.name(),null,null),request.imageRepository(),request.imageTag());
            ((ObjectNode)app.raw()).put("description",request.description()).put("build_pack","dockerimage")
                .put("ports_exposes","8080");
            f.applications.put("new-app",new CoolifyApplicationSummary("new-app",app.name(),null,"exited",
                app.imageRepository(),app.imageTag(),app.raw()));
            return "new-app";
        }).when(f.api).createDockerImageApplication(eq(f.connection),any());
        transfer = service(policy);
    }

    private SharedServiceTransfer service(SharedServiceTransferPolicy selected) {
        var target=new SharedServiceTransferStore(f.jdbc,f.mapper,f.ownership,routes,audit,selected);
        var proxy=new ProxyFactory(target);
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(new TransactionInterceptor(f.transactions,new AnnotationTransactionAttributeSource()));
        return new SharedServiceTransfer(selected,f.services,f.implementation,f.targets,f.resolver,f.api,f.ownership,
            f.journal,(SharedServiceTransferStore)proxy.getProxy());
    }

    private AIWorkspaceRouteStore.Binding binding(DeploymentTargetProfileEntity profile, String application) {
        return new AIWorkspaceRouteStore.Binding("registry",profile.getId(),AIWorkspaceRouteStore.profileIdentity(f.mapper,profile),
            application,List.of());
    }

    private void setupRoute() {
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V206__ai_workspace_durable_domain_routes.sql"))
            .execute(f.jdbc.getDataSource());
        f.jdbc.execute("CREATE TABLE ai_workspace_domains(id VARCHAR,hostname VARCHAR,domain_type VARCHAR,installation_entity_id VARCHAR,status VARCHAR)");
        f.jdbc.execute("CREATE TABLE ai_workspace_installations(id VARCHAR,status VARCHAR,delivery_mode VARCHAR)");
        f.jdbc.update("INSERT INTO ai_workspace_installations VALUES('installation','ACTIVE','STANDALONE')");
        f.jdbc.update("INSERT INTO ai_workspace_domains VALUES('id','managed.example.test','PLATFORM_DEFAULT','installation','PENDING')");
        var claim=routes.claim(binding(source,"old-app"));
        routes.unchanged(claim);
        f.jdbc.update("UPDATE ai_workspace_route_reconciliations SET expected_provider_domains=?",
            f.mapper.valueToTree(domains.split(",")).toString());
    }

    private SharedServiceTransfer.Confirmation confirmation(SharedServiceTransfer.Review review) {
        return new SharedServiceTransfer.Confirmation(review.reviewId(),review.step().name()+" "+review.serviceRef());
    }

    private void prepare() {
        var first=transfer.review();
        assertThat(first.step()).isEqualTo(PREPARE);
        transfer.confirm(PREPARE,confirmation(first));
        assertThat(f.row().getDetailsJson()).contains("old-app").doesNotContain("new-app");
        assertThatThrownBy(() -> transfer.confirm(PREPARE,confirmation(first))).isInstanceOf(ResponseStatusException.class);
        startTestDestination();
    }

    private void startTestDestination() {
        var app=f.applications.get("new-app");
        f.applications.put("new-app",new CoolifyApplicationSummary(app.uuid(),app.name(),domains,"running:healthy",
            app.imageRepository(),app.imageTag(),app.raw()));
        policy=activationPolicy("review-2","deployment");
        transfer=service(policy);
    }

    private SharedServiceTransferPolicy activationPolicy(String evidence, String job) {
        return new SharedServiceTransferPolicy(policy.registryId(),policy.serviceRef(),policy.environment(),
            policy.sourceProfile(),policy.sourceApplication(),policy.sourceName(),policy.destinationProfile(),policy.sourceCommit(),
            policy.imageDigest(),policy.evidenceRef(),evidence,job,policy.legacyBridgeCommit(),policy.bridgePlacement(),null);
    }

    private SharedServiceTransferPolicy bridgeFix(String oldCommit) {
        return new SharedServiceTransferPolicy(policy.registryId(),policy.serviceRef(),policy.environment(),
            policy.sourceProfile(),policy.sourceApplication(),policy.sourceName(),policy.destinationProfile(),
            "c".repeat(40),policy.imageDigest(),policy.evidenceRef(),null,null,oldCommit,null,null);
    }

    @Test void auditedRecoveryCompletesOnlyTheOriginalEmptyEngageCreation() {
        configure(Product.ENGAGE);
        String uuid="a".repeat(24);
        doThrow(new IllegalStateException("lost readback")).when(f.api).createDockerImageApplication(eq(f.connection),any());
        var first=transfer.review();
        assertThatThrownBy(() -> transfer.confirm(PREPARE,confirmation(first))).hasMessageContaining("lost readback");
        var pending=f.journal.latest("registry").orElseThrow();
        var timestamp=f.journal.pendingSince(pending).toString();
        var recovery=new SharedServiceTransferPolicy.EngageRecovery(pending.id(),uuid,30,42,1,first.routeGeneration());
        policy=new SharedServiceTransferPolicy(policy.registryId(),policy.serviceRef(),policy.environment(),
            policy.sourceProfile(),policy.sourceApplication(),policy.sourceName(),policy.destinationProfile(),
            policy.sourceCommit(),policy.imageDigest(),policy.evidenceRef(),null,null,null,null,recovery);
        transfer=service(policy);
        var app=f.image(f.app(uuid,pending.location().name(),null,null),policy.product().repository,policy.immutableTag());
        ((ObjectNode)app.raw()).put("build_pack","dockerimage").put("ports_exposes","8080").put("created_at",timestamp)
            .put("description","Managed product service "+policy.serviceRef()).put("health_check_enabled",true)
            .put("health_check_port","8080").put("health_check_path","/health");
        f.applications.put(uuid,new CoolifyApplicationSummary(uuid,app.name(),null,"exited:unhealthy",
            app.imageRepository(),app.imageTag(),app.raw()));
        var events=f.mapper.createObjectNode().put("total",1).put("current_page",1).put("last_page",1);
        var event=events.putArray("data").addObject().put("id",30).put("resource_uuid",uuid).put("resource_name",app.name())
            .put("resource_type","application").put("team_id",1).put("source","api").put("actor_type","api_token")
            .put("event","api.application.created").put("created_at",timestamp);
        when(f.api.hasNoApplicationSettings(f.connection,uuid)).thenReturn(true);
        when(f.api.transferCreationAudit(f.connection)).thenReturn(events);
        when(f.api.applicationDeploymentHistory(f.connection,uuid)).thenReturn(List.of());
        var issued=transfer.review();
        assertThat(issued.step()).isEqualTo(RECOVER);
        assertThatThrownBy(() -> transfer.confirm(RECOVER,confirmation(issued))).hasMessageContaining("409");
        var confirmation=new SharedServiceTransfer.Confirmation(issued.reviewId(),issued.requiredConfirmation());
        event.put("team_id",2);
        assertThatThrownBy(() -> transfer.confirm(RECOVER,confirmation)).hasMessageContaining("409");
        event.put("team_id",1);
        events.put("last_page",2);
        assertThatThrownBy(transfer::review).hasMessageContaining("409");
        events.put("last_page",1);
        when(f.api.hasNoApplicationSettings(f.connection,uuid)).thenReturn(false);
        assertThatThrownBy(transfer::review).hasMessageContaining("409");
        when(f.api.hasNoApplicationSettings(f.connection,uuid)).thenReturn(true);
        assertThat(f.journal.latest("registry")).contains(pending);
        var retry=transfer.review();
        var result=transfer.confirm(RECOVER,new SharedServiceTransfer.Confirmation(retry.reviewId(),retry.requiredConfirmation()));
        assertThat(result.receiptId()).isEqualTo(pending.id());
        assertThat(result.destinationApplication()).isEqualTo(uuid);
        assertThat(f.row().getDetailsJson()).contains("old-app");
        assertThatThrownBy(transfer::review).hasMessageContaining("409");
        verify(f.api,times(1)).createDockerImageApplication(eq(f.connection),any());
    }

    @Test void dedicatedBridgeRequiresBothInventoriesAndExactWorker() {
        configure(Product.SHOPIFY);
        duplicateImportIds();
        var proof=new SharedServiceTransferPolicy.BridgePlacement("project","environment","live","prod");
        policy=new SharedServiceTransferPolicy(policy.registryId(),policy.serviceRef(),policy.environment(),
            policy.sourceProfile(),policy.sourceApplication(),policy.sourceName(),policy.destinationProfile(),
            "c".repeat(40),policy.imageDigest(),policy.evidenceRef(),null,null,policy.sourceCommit(),proof,null);
        transfer=service(policy);
        var project=f.mapper.createObjectNode().put("uuid","live").put("id",11).put("name","product-shopify-bridge-prod");
        var registered=f.api.listProjects(f.connection).getFirst();
        when(f.api.listProjects(legacy)).thenReturn(List.of(registered,new CoolifyProjectSummary("live","live",null,project)));
        var env=f.mapper.createObjectNode().put("uuid","prod").put("name","production").put("id",21).put("project_id",11);
        env.putArray("applications").addObject().put("uuid","old-app").put("name","legacy").put("environment_id",21);
        when(f.api.getEnvironment(legacy,"live","prod")).thenReturn(Optional.of(
            new CoolifyEnvironmentSummary("prod","production","live",null,env)));
        ((ObjectNode)original.raw()).put("environment_id",21);
        assertThatThrownBy(transfer::review).hasMessageContaining("409");
        var empty=f.api.getEnvironment(f.connection,"project","environment");
        when(f.api.getEnvironment(legacy,"project","environment")).thenReturn(empty);
        var review=transfer.review();
        assertThat(review.requiredConfirmation()).endsWith(" VERIFY PROJECT live");
        ((ObjectNode)original.raw()).put("server_uuid","another");
        assertThatThrownBy(() -> transfer.confirm(PREPARE,new SharedServiceTransfer.Confirmation(
            review.reviewId(),review.requiredConfirmation()))).hasMessageContaining("409");
        ((ObjectNode)original.raw()).put("server_uuid","server");
        for (var step: List.of(PREPARE,ACTIVATE)) {
            var next=transfer.review();
            transfer.confirm(step,new SharedServiceTransfer.Confirmation(next.reviewId(),next.requiredConfirmation()));
            if (step==PREPARE) startTestDestination();
        }
        assertThat(f.row().getDetailsJson()).contains("new-app");
    }

    @Test void reviewedBridgePatchPinsBothRevisionsAndRequiresSeparateConfirmations() {
        configure(Product.SHOPIFY);
        assertThatThrownBy(service(bridgeFix("d".repeat(40)))::review).hasMessageContaining("409");
        policy=bridgeFix(policy.sourceCommit());
        transfer=service(policy);
        for (var step : List.of(PREPARE,ACTIVATE)) {
            var review=transfer.review();
            assertThat(review.step()).isEqualTo(step);
            assertThat(review.legacyImageTag()).isEqualTo("a".repeat(40)+"-shopify-bridge");
            assertThatThrownBy(() -> transfer.confirm(step,confirmation(review))).hasMessageContaining("409");
            transfer.confirm(step,new SharedServiceTransfer.Confirmation(review.reviewId(),
                step+" shopify-bridge-prod REPLACE BRIDGE "+"c".repeat(40)));
            if (step==PREPARE) startTestDestination();
        }
        assertThat(f.row().getDetailsJson()).contains("c".repeat(40)).doesNotContain("a".repeat(40));
    }

    @ParameterizedTest @EnumSource(value=Product.class,names={"MCP","ENGAGE"})
    void bridgePatchNeverChangesOtherProducts(Product product) {
        configure(product);
        assertThatThrownBy(service(bridgeFix(policy.sourceCommit()))::review).hasMessageContaining("409");
    }

    // The old controller is synthetic. Only the disposable destination uses real HTTPS.
    @Test
    @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named="transfer.lab",matches="MCP|SHOPIFY|ENGAGE")
    void isolatedControllerRehearsal() throws Exception {
        Product product = Product.valueOf(System.getProperty("transfer.lab"));
        var lab = new SharedServiceTransferLab(f);
        configure(product, System.getProperty("transfer.lab.commit"), System.getProperty("transfer.lab.digest"),
            product.name().toLowerCase(java.util.Locale.ROOT)+".example.test");
        lab.attach(f);
        var first = transfer.review();
        assertThat(first.step()).isEqualTo(PREPARE);
        var prepared = transfer.confirm(PREPARE,confirmation(first));
        String uuid = prepared.destinationApplication();
        assertThat(f.row().getDetailsJson()).contains("old-app").doesNotContain(uuid);
        assertThatThrownBy(transfer::review).isInstanceOf(ResponseStatusException.class);
        var job = lab.deploy(uuid,product,domains,policy);
        transfer = service(activationPolicy("independent-lab-check",job));
        var second = transfer.review();
        assertThat(second.step()).isEqualTo(ACTIVATE);
        assertThat(second.destinationApplication()).isEqualTo(uuid);
        assertThatThrownBy(() -> transfer.confirm(ACTIVATE,confirmation(first))).isInstanceOf(ResponseStatusException.class);
        transfer.confirm(ACTIVATE,confirmation(second));
        var context = f.ownership.context(f.row(),f.target,lab.connection,f.implementation.sharedServiceName(f.row()));
        assertThat(f.ownership.observe(f.ownership.existing(context)).uuid()).isEqualTo(uuid);
        assertThat(f.row().getDetailsJson()).contains(uuid,"preservedSetting","serviceOwnershipReceiptId").doesNotContain("old-app");
        if (product == Product.ENGAGE) {
            assertThat(routes.isApplied(binding(f.target,uuid),"managed.example.test")).isTrue();
            assertThat(routes.isApplied(binding(source,"old-app"),"managed.example.test")).isFalse();
            assertThat(f.jdbc.queryForObject("SELECT status FROM ai_workspace_domains",String.class)).isEqualTo("PENDING");
        } else {
            assertThat(f.jdbc.queryForObject("SELECT product_service_id FROM shopify_store_connections",String.class))
                .isEqualTo(product==Product.MCP?"bridge":"registry");
        }
        verifyNoInteractions(f.secrets);
    }

    @Test void activationEvidenceCannotBePreauthorizedDuringPreparation() {
        configure(Product.ENGAGE);
        for (var invalid : List.of(activationPolicy("premature",null),activationPolicy(null,"job"),
                activationPolicy("premature","job"))) {
            assertThatThrownBy(service(invalid)::review).hasMessageContaining("409");
        }
        assertThat(f.journal.latest("registry")).isEmpty();
        verify(f.api,never()).createDockerImageApplication(any(),any());
    }

    @ParameterizedTest @EnumSource(Product.class)
    void onlyNewResourceIsOwnedAndBindingsStayIntact(Product product) {
        configure(product);
        prepare();
        var review=transfer.review();
        assertThat(review.step()).isEqualTo(ACTIVATE);
        transfer.confirm(ACTIVATE,confirmation(review));
        assertThat(f.row().getDetailsJson()).contains("new-app","preservedSetting","serviceOwnershipReceiptId")
            .doesNotContain("old-app","synthetic-private");
        assertThat(f.row().getSecretName()).isEqualTo("MANAGED_PRODUCT_SHARED_API_KEY");
        assertThat(f.row().getBaseUrl()).isEqualTo("https://fixed.example.test");
        assertThat(f.journal.latest("registry").orElseThrow().uuid()).isEqualTo("new-app");
        var context=f.ownership.context(f.row(),f.target,f.connection,f.implementation.sharedServiceName(f.row()));
        assertThat(f.ownership.observe(f.ownership.existing(context)).uuid()).isEqualTo("new-app");
        if (product==Product.ENGAGE) {
            assertThat(routes.isApplied(binding(f.target,"new-app"),"managed.example.test")).isTrue();
            assertThat(routes.isApplied(binding(source,"old-app"),"managed.example.test")).isFalse();
            assertThat(f.row().getDetailsJson()).doesNotContain("stale.example.test");
            assertThat(f.jdbc.queryForObject("SELECT status FROM ai_workspace_domains",String.class)).isEqualTo("PENDING");
        } else {
            assertThat(f.jdbc.queryForObject("SELECT product_service_id FROM shopify_store_connections",String.class))
                .isEqualTo(product==Product.MCP?"bridge":"registry");
        }
        assertThatThrownBy(transfer::review).isInstanceOf(ResponseStatusException.class);
        verify(f.api,never()).start(any(),any(),anyBoolean(),anyBoolean());
        verify(f.api,never()).updateEnvironmentVariables(any(),any(),any());
        verifyNoInteractions(f.secrets);
    }

    @Test void noCustomerOrCrossActorActivation() {
        configure(Product.MCP);
        signIn("customer",PlatformRole.CUSTOMER_ADMIN);
        assertThatThrownBy(transfer::review).hasMessageContaining("403");
        signIn("admin",PlatformRole.PLATFORM_ADMIN);
        var issued=transfer.review();
        assertThatThrownBy(() -> transfer.confirm(ACTIVATE,confirmation(issued))).hasMessageContaining("409");
        signIn("another",PlatformRole.PLATFORM_ADMIN);
        assertThatThrownBy(() -> transfer.confirm(PREPARE,confirmation(issued))).hasMessageContaining("409");
        assertThat(f.journal.latest("registry")).isEmpty();
    }

    @Test void restartedOperatorMustReviewAgainAndMatchesNativeListToDetailOverHttp() throws Exception {
        configure(Product.MCP);
        prepare();
        var stale=transfer.review();
        transfer=service(policy);
        assertThatThrownBy(() -> transfer.confirm(ACTIVATE,confirmation(stale))).hasMessageContaining("409");
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        var requests=new CopyOnWriteArrayList<String>();
        String listPath="/api/v1/deployments/applications/new-app?skip=0&take=100";
        String jobPath="/api/v1/deployments/deployment";
        var history=f.mapper.createObjectNode().put("count",1);
        history.putArray("deployments").add(job(false));
        server.createContext("/api/v1/", exchange -> {
            try (exchange) {
                String path=exchange.getRequestURI().toString();
                requests.add(path);
                if (!"GET".equals(exchange.getRequestMethod()) || !List.of(listPath,jobPath).contains(path)) {
                    exchange.sendResponseHeaders(400,-1);
                    return;
                }
                byte[] body=f.mapper.writeValueAsBytes(path.equals(listPath) ? history : job(true));
                exchange.getResponseHeaders().set("Content-Type","application/json");
                exchange.sendResponseHeaders(200,body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        try {
            var local=new CoolifyConnection("http://127.0.0.1:"+server.getAddress().getPort(),"synthetic",config);
            var client=new CoolifyApiClient(f.mapper);
            doAnswer(call -> client.applicationDeploymentHistory(local,call.getArgument(1)))
                .when(f.api).applicationDeploymentHistory(eq(f.connection),anyString());
            doAnswer(call -> client.getDeployment(local,call.getArgument(1)))
                .when(f.api).getDeployment(eq(f.connection),anyString());
            var issued=transfer.review();
            assertThat(issued.step()).isEqualTo(ACTIVATE);
            transfer.confirm(ACTIVATE,confirmation(issued));
            assertThat(requests).containsExactly(listPath,jobPath,listPath,jobPath);
            assertThat(f.row().getDetailsJson()).contains("new-app");
            verify(f.api,times(1)).createDockerImageApplication(any(),any());
        } finally {
            server.stop(0);
        }
    }

    @ParameterizedTest
    @ValueSource(strings={"no-job","multiple","no-detail","wrong-native-id","wrong-uuid","foreign-list",
        "contradictory-id","wrong-job","missing-id","preview","rollback","unfinished","missing-time",
        "different-time","invalid-time","backwards","future","replaced-job"})
    void activationRejectsChangedOrAmbiguousDeploymentProof(String scenario) {
        configure(Product.SHOPIFY);
        prepare();
        var issued=transfer.review();
        var listed=job(false);
        var detail=job(true);
        switch (scenario) {
            case "wrong-native-id" -> listed.put("application_id","77");
            case "wrong-uuid" -> detail.withObject("/application").put("uuid","other");
            case "foreign-list" -> listed.putObject("application").put("uuid","other");
            case "contradictory-id" -> detail.put("application_id","77");
            case "wrong-job" -> detail.put("deployment_uuid","foreign");
            case "missing-id" -> detail.withObject("/application").remove("id");
            case "preview" -> listed.put("pull_request_id",1);
            case "rollback" -> detail.put("rollback",true);
            case "unfinished" -> detail.put("status","in_progress");
            case "missing-time" -> listed.remove("finished_at");
            case "different-time" -> detail.put("created_at","2026-01-01T09:30:00Z");
            case "backwards","future","invalid-time","replaced-job" -> {
                String finish=switch(scenario) {
                    case "backwards" -> "2025-01-01T00:00:00Z";
                    case "future" -> "2999-01-01T00:00:00Z";
                    case "replaced-job" -> "2026-01-01T10:31:00Z";
                    default -> "not a date";
                };
                listed.put("finished_at",finish);
                detail.put("finished_at",finish);
            }
            case "no-job","multiple","no-detail" -> { }
            default -> throw new AssertionError(scenario);
        }
        stubDeployment(listed,detail);
        if (scenario.equals("no-job")) doReturn(List.of()).when(f.api).applicationDeploymentHistory(f.connection,"new-app");
        if (scenario.equals("multiple")) doReturn(List.of(summary(listed),summary(listed)))
            .when(f.api).applicationDeploymentHistory(f.connection,"new-app");
        if (scenario.equals("no-detail")) doReturn(Optional.empty()).when(f.api).getDeployment(f.connection,"deployment");
        assertThatThrownBy(() -> transfer.confirm(ACTIVATE,confirmation(issued))).hasMessageContaining("409");
        assertThat(f.row().getDetailsJson()).contains("old-app").doesNotContain("new-app");
        assertThat(f.jdbc.queryForObject("SELECT COUNT(*) FROM platform_audit_events",Integer.class)).isOne();
    }

    @Test void changedStoreOrJobBlocksEvenWithSameStatusAndRelease() {
        configure(Product.SHOPIFY);
        var issued=transfer.review();
        f.jdbc.update("UPDATE shopify_store_connections SET customer_id='other'");
        assertThatThrownBy(() -> transfer.confirm(PREPARE,confirmation(issued))).hasMessageContaining("409");
        assertThat(f.journal.latest("registry")).isEmpty();
        f.jdbc.update("UPDATE shopify_store_connections SET customer_id='customer'");
        f.jdbc.update("INSERT INTO shopify_store_provisioning_jobs VALUES('job','READY','lease')");
        assertThatThrownBy(transfer::review).hasMessageContaining("409");
    }

    @ParameterizedTest @EnumSource(value=Product.class, names={"SHOPIFY","MCP"})
    void boundStoreAndCredentialMustMatchAtReview(Product product) {
        configure(product);
        f.jdbc.update("UPDATE platform_deployments SET customer_id='other'");
        assertThatThrownBy(transfer::review).hasMessageContaining("409");
        f.jdbc.update("UPDATE platform_deployments SET customer_id='customer'");
        f.jdbc.update("UPDATE platform_consumers SET bound_deployment_id='other'");
        assertThatThrownBy(transfer::review).hasMessageContaining("409");
        f.jdbc.update("UPDATE platform_consumers SET bound_deployment_id='brain'");
        f.jdbc.update("UPDATE platform_secrets SET deployment_id='other'");
        assertThatThrownBy(transfer::review).hasMessageContaining("409");
        f.jdbc.update("UPDATE platform_secrets SET deployment_id='brain'");
        assertThat(transfer.review().stores()).isOne();
        f.jdbc.update("DELETE FROM platform_secrets");
        assertThatThrownBy(transfer::review).hasMessageContaining("409");
        verifyNoInteractions(f.secrets);
    }

    @Test void foreignReferenceCannotBeAdoptedEvenIfItsMetadataIsValid() {
        configure(Product.SHOPIFY);
        String other = ShopifyStoreCredentialService.accessTokenSecretRef("elsewhere.example.test");
        f.jdbc.update("UPDATE platform_secrets SET name=?",other);
        f.jdbc.update("UPDATE shopify_store_connections SET details_json=?",STORE_SETTINGS.replace(ACCESS_REF,other));
        assertThatThrownBy(transfer::review).hasMessageContaining("409").hasMessageNotContaining(other);
        assertThat(f.journal.latest("registry")).isEmpty();
    }

    @Test void changedCredentialLifecycleOrMissingContinuityStateBlocksReview() {
        configure(Product.MCP);
        for (var settings: List.of(STORE_SETTINGS.replace("false","true"),
                STORE_SETTINGS.replace("false","false,\"refreshTokenSecretRef\":\"unexpected\""),
                STORE_SETTINGS.replace("READY","MISSING"), STORE_SETTINGS.replace("ACTIVE","PAYMENT_ISSUE"),
                STORE_SETTINGS.replace("packageState","removed"), STORE_SETTINGS.replace("webhook","removed"))) {
            f.jdbc.update("UPDATE shopify_store_connections SET details_json=?",settings);
            assertThatThrownBy(transfer::review).hasMessageContaining("409");
        }
    }

    @Test void credentialRotationAfterReviewPreventsActivation() {
        configure(Product.SHOPIFY);
        prepare();
        var issued=transfer.review();
        f.jdbc.update("UPDATE platform_secrets SET updated_at=TIMESTAMP '2020-01-01 00:00:00'");
        assertThatThrownBy(() -> transfer.confirm(ACTIVATE,confirmation(issued))).hasMessageContaining("409");
        assertThat(f.row().getDetailsJson()).contains("old-app");
        verifyNoInteractions(f.secrets);
    }

    @Test void sameConsumerIdWithChangedReleaseRequiresFreshReview() {
        configure(Product.MCP);
        var issued=transfer.review();
        f.jdbc.update("UPDATE platform_consumers SET bound_release_id='r2', binding_revision=2");
        assertThatThrownBy(() -> transfer.confirm(PREPARE,confirmation(issued))).hasMessageContaining("409");
        assertThat(f.journal.latest("registry")).isEmpty();
    }

    @ParameterizedTest @EnumSource(value=Product.class, names={"SHOPIFY","MCP"})
    void existingTierDifferenceRequiresExplicitPreservationAtBothSteps(Product product) {
        configure(product);
        var settings = STORE_SETTINGS.replaceFirst("STARTER","ELITE");
        f.jdbc.update("UPDATE shopify_store_connections SET details_json=?",settings);
        for (var step : List.of(PREPARE, ACTIVATE)) {
            var review=transfer.review();
            assertThat(review.storeTierMismatch()).isTrue();
            assertThat(review.toString()).doesNotContain("shop.example.test",ACCESS_REF);
            assertThatThrownBy(() -> transfer.confirm(step,confirmation(review))).hasMessageContaining("409");
            transfer.confirm(step,new SharedServiceTransfer.Confirmation(review.reviewId(),
                step+" "+policy.serviceRef()+" KEEP EXISTING TIERS"));
            if (step==PREPARE) startTestDestination();
            assertThat(f.jdbc.queryForObject("SELECT details_json FROM shopify_store_connections",String.class))
                .isEqualTo(settings);
        }
        assertThat(f.jdbc.queryForList("SELECT details_json FROM platform_audit_events",String.class))
            .hasSize(2).allSatisfy(event -> assertThat(event).contains("\"preservedTierMismatch\":true")
                .doesNotContain(ACCESS_REF,"shop.example.test"));
        verifyNoInteractions(f.secrets);
    }

    @Test void missedCreateResponseLeavesPendingAndCannotBeReplayed() {
        configure(Product.MCP);
        doThrow(new IllegalStateException("timeout")).when(f.api).createDockerImageApplication(eq(f.connection),any());
        var issued=transfer.review();
        assertThatThrownBy(() -> transfer.confirm(PREPARE,confirmation(issued))).hasMessageContaining("timeout");
        f.assertPending("CREATE_PENDING");
        assertThatThrownBy(transfer::review).hasMessageContaining("409");
        verify(f.api,times(1)).createDockerImageApplication(any(),any());
        assertThat(f.row().getDetailsJson()).contains("old-app");
    }

    @Test void noAdoptionOrActivationWithoutIndependentEvidence() {
        configure(Product.MCP);
        prepare();
        var withoutApproval = service(activationPolicy(null,null));
        assertThatThrownBy(withoutApproval::review).hasMessageContaining("409");
        f.jdbc.update("DELETE FROM platform_audit_events");
        assertThatThrownBy(transfer::review).hasMessageContaining("409");
    }

    @Test void routeChangesAndLeasesBlockCutover() {
        configure(Product.ENGAGE);
        prepare();
        var issued=transfer.review();
        f.jdbc.update("UPDATE ai_workspace_domains SET status='VERIFIED'");
        assertThatThrownBy(() -> transfer.confirm(ACTIVATE,confirmation(issued))).hasMessageContaining("409");
        f.jdbc.update("UPDATE ai_workspace_domains SET status='PENDING'");
        f.jdbc.update("UPDATE ai_workspace_route_reconciliations SET lease_token='pending'");
        assertThatThrownBy(transfer::review).hasMessageContaining("409");
        assertThat(f.row().getDetailsJson()).contains("old-app");
    }

    private void engageWithOriginLinks() {
        configure(Product.ENGAGE);
        f.jdbc.execute("CREATE TABLE platform_customers(id VARCHAR, status VARCHAR)");
        f.jdbc.update("INSERT INTO platform_customers VALUES('customer','ACTIVE')");
        f.jdbc.execute("CREATE TABLE platform_deployments(id VARCHAR, customer_id VARCHAR, tenant_id VARCHAR, archived_at TIMESTAMP)");
        f.jdbc.update("INSERT INTO platform_deployments VALUES('brain','customer','tenant',NULL)");
        f.jdbc.execute("CREATE TABLE platform_consumers(id VARCHAR, customer_id VARCHAR, status VARCHAR, bound_deployment_id VARCHAR)");
        f.jdbc.update("INSERT INTO platform_consumers VALUES('consumer','customer','ACTIVE','brain')");
        for (String column : List.of("customer_id","consumer_entity_id","allowed_origins_json"))
            f.jdbc.execute("ALTER TABLE ai_workspace_installations ADD "+column+" VARCHAR");
        f.jdbc.update("""
            UPDATE ai_workspace_installations SET customer_id='customer',consumer_entity_id='consumer',
                allowed_origins_json='["https://managed.example.test"]'
            """);
        f.jdbc.update("UPDATE ai_workspace_domains SET status='VERIFIED'");
        for (String column : List.of("customer_id","tenant_id","deployment_id","status","worker_token"))
            f.jdbc.execute("ALTER TABLE deployment_managed_dependency_graphs ADD "+column+" VARCHAR");
        for (String id : List.of("first","second"))
            f.jdbc.update("""
                INSERT INTO deployment_managed_dependency_graphs VALUES(?,?,'customer','tenant','brain','READY',NULL)
                """,id,"{\"origins\":[\"https://managed.example.test\"]}");
    }

    @Test void reviewedEngageWebsiteLinksRemainUsableButNeverAuthorizeDeletionOrAnotherGraph() {
        engageWithOriginLinks();
        assertThat(transfer.review().verifiedOriginLinks()).isEqualTo(2);
        prepare();
        var review=transfer.review();
        transfer.confirm(ACTIVATE,confirmation(review));
        var context=f.ownership.context(f.row(),f.target,f.connection,f.implementation.sharedServiceName(f.row()));
        var binding=f.ownership.existing(context);
        assertThat(f.ownership.observe(binding).uuid()).isEqualTo("new-app");
        assertThatThrownBy(() -> f.ownership.beginDeletion(binding)).hasMessageContaining("409");
        assertThat(f.journalState()).isEqualTo("OWNED");
        f.jdbc.update("UPDATE deployment_managed_dependency_graphs SET id='replacement' WHERE id='first'");
        assertThatThrownBy(() -> f.ownership.observe(binding)).hasMessageContaining("409");
        verify(f.api,never()).delete(any(),any(),anyBoolean(),anyBoolean(),anyBoolean(),anyBoolean());
    }

    @Test void graphIdentityChangedDuringEngageReviewInvalidatesTheDestination() {
        engageWithOriginLinks();
        prepare();
        var issued=transfer.review();
        f.jdbc.update("UPDATE deployment_managed_dependency_graphs SET id='other' WHERE id='second'");
        assertThatThrownBy(() -> transfer.confirm(ACTIVATE,confirmation(issued))).hasMessageContaining("409");
        assertThat(f.row().getDetailsJson()).contains("old-app");
        assertThat(routes.isApplied(binding(source,"old-app"),"managed.example.test")).isTrue();
    }

    @Test void matchingWebsiteCannotHideAResourceClaimOrOtherReference() {
        engageWithOriginLinks();
        for (String record : List.of(
                "{\"origins\":[\"https://managed.example.test\"],\"nodes\":[{\"applicationUuid\":\"old-app\"}]}",
                "{\"origins\":[\"https://managed.example.test\"],\"callbacks\":{\"url\":\"https://managed.example.test/hook\"}}",
                "{\"origins\":[\"https://managed.example.test\",\"old-app\"]}",
                "{\"origins\":[\"https://managed.example.test/path\"]}",
                "{\"origins\":[\"https://fixed.example.test\"]}",
                "{\"origins\":{\"url\":\"https://managed.example.test\"}}")) {
            f.jdbc.update("UPDATE deployment_managed_dependency_graphs SET state_json=? WHERE id='first'",record);
            assertThatThrownBy(transfer::review).hasMessageContaining("409");
        }
        assertThat(f.journal.latest("registry")).isEmpty();
    }

    @Test void verifiedOriginNeedsSameCustomerTenantBrainAndExplicitPermission() {
        engageWithOriginLinks();
        for (String column : List.of("customer_id","tenant_id","deployment_id","worker_token","status")) {
            var before=f.jdbc.queryForObject("SELECT "+column+" FROM deployment_managed_dependency_graphs WHERE id='first'",String.class);
            f.jdbc.update("UPDATE deployment_managed_dependency_graphs SET "+column+"='different' WHERE id='first'");
            assertThatThrownBy(transfer::review).hasMessageContaining("409");
            f.jdbc.update("UPDATE deployment_managed_dependency_graphs SET "+column+"=? WHERE id='first'",before);
        }
        f.jdbc.update("UPDATE ai_workspace_domains SET status='PENDING'");
        assertThatThrownBy(transfer::review).hasMessageContaining("409");
        f.jdbc.update("UPDATE ai_workspace_domains SET status='VERIFIED'");
        assertThat(transfer.review().verifiedOriginLinks()).isEqualTo(2);
        f.jdbc.update("UPDATE ai_workspace_installations SET allowed_origins_json='[]'");
        assertThatThrownBy(transfer::review).hasMessageContaining("409");
    }

    @Test void activationAuditFailureRollsBackRouteAndRegistry() {
        configure(Product.ENGAGE);
        prepare();
        var issued=transfer.review();
        doThrow(new IllegalStateException("audit")).when(audit).record(eq("MANAGED_TRANSFER_ACTIVATED"),any(),any(),anyMap());
        assertThatThrownBy(() -> transfer.confirm(ACTIVATE,confirmation(issued))).hasMessageContaining("audit");
        assertThat(f.row().getDetailsJson()).contains("old-app").doesNotContain("new-app");
        assertThat(routes.isApplied(binding(source,"old-app"),"managed.example.test")).isTrue();
    }

    @Test void wrongBuildOrDestinationCollisionDoesNotBecomeAuthority() {
        configure(Product.SHOPIFY);
        f.applications.put("foreign",f.app("foreign","other",domains,null));
        assertThatThrownBy(transfer::review).hasMessageContaining("409");
        f.applications.clear();
        prepare();
        f.applications.put("new-app",f.image(f.applications.get("new-app"),policy.product().repository,"other"));
        assertThatThrownBy(transfer::review).hasMessageContaining("409");
        assertThat(f.row().getDetailsJson()).contains("old-app");
    }

    @Test void digestFieldAloneDoesNotProveTheDeploymentUsesThatImage() {
        configure(Product.SHOPIFY);
        var sourceRecord=(ObjectNode)original.raw();
        sourceRecord.remove("build_pack");
        assertThatThrownBy(transfer::review).hasMessageContaining("409");
        sourceRecord.put("build_pack","dockerimage");
        prepare();
        var replacement=(ObjectNode)f.applications.get("new-app").raw();
        replacement.put("build_pack","dockercompose");
        assertThatThrownBy(transfer::review).hasMessageContaining("409");
        replacement.put("build_pack","dockerimage").put("dockerfile","FROM example");
        assertThatThrownBy(transfer::review).hasMessageContaining("409");
        replacement.putNull("dockerfile").put("ports_exposes","80");
        assertThatThrownBy(transfer::review).hasMessageContaining("409");
        assertThat(f.row().getDetailsJson()).contains("old-app");
    }

    @Test void newConflictingRouteAfterReviewStopsActivation() {
        configure(Product.ENGAGE);
        prepare();
        var review = transfer.review();
        f.applications.put("foreign",f.app("foreign","other","https://managed.example.test",null));
        assertThatThrownBy(() -> transfer.confirm(ACTIVATE,confirmation(review))).hasMessageContaining("409");
        assertThat(routes.isApplied(binding(source,"old-app"),"managed.example.test")).isTrue();
        assertThat(f.row().getDetailsJson()).contains("old-app");
    }

    private void duplicateImportIds() {
        f.details("""
            {"providerType":"COOLIFY","targetProfileId":"old-target","coolifyApplicationUuid":"old-app",
             "coolifyProjectUuid":"project","coolifyEnvironmentUuid":"environment","coolifyServerUuid":"server",
             "coolifyDestinationUuid":"destination","coolifyProjectName":"stale","coolifyApplicationName":"stale",
             "shopifyBridgeBilling":{"mode":"existing"}}
            """);
        f.jdbc.update("""
            UPDATE platform_managed_product_services SET railway_project_id='project',railway_environment_id='environment',
                railway_service_id='old-app' WHERE id='registry'
            """);
    }

    @Test void onlyReviewedBridgeActivationCanRetireDuplicateIds() throws Exception {
        configure(Product.SHOPIFY);
        duplicateImportIds();
        assertThatThrownBy(() -> f.ownership.context(f.row(),source,legacy,"legacy")).hasMessageContaining("409");
        assertThatThrownBy(() -> f.provisioning.reconcile(policy.serviceRef())).hasMessageContaining("409");
        assertThat(transfer.review().clearDuplicateProviderIds()).isTrue();
        prepare();
        assertThat(f.row().getRailwayServiceId()).isEqualTo("old-app");
        var review=transfer.review();
        assertThat(review.clearDuplicateProviderIds()).isTrue();
        transfer.confirm(ACTIVATE,confirmation(review));
        var service=f.row();
        assertThat(service.getRailwayServiceId()).isNull();
        assertThat(service.getRailwayProjectId()).isNull();
        assertThat(service.getRailwayEnvironmentId()).isNull();
        var details=f.mapper.readTree(service.getDetailsJson());
        assertThat(details.at("/shopifyBridgeBilling/mode").asText()).isEqualTo("existing");
        assertThat(details.has("coolifyProjectName")).isFalse();
        assertThat(details.path("coolifyApplicationName").asText()).isEqualTo(f.implementation.sharedServiceName(service));
        var context=f.ownership.context(service,f.target,f.connection,f.implementation.sharedServiceName(service));
        assertThat(f.ownership.observe(f.ownership.existing(context)).uuid()).isEqualTo("new-app");
    }

    @Test void arbitraryOrPartialLegacyBindingsStayBlocked() {
        configure(Product.SHOPIFY);
        for (String column : List.of("railway_project_id","railway_environment_id","railway_service_id")) {
            for (String value : new String[]{null,"other"}) {
                duplicateImportIds();
                f.jdbc.update("UPDATE platform_managed_product_services SET "+column+"=? WHERE id='registry'",value);
                assertThatThrownBy(transfer::review).hasMessageContaining("409");
            }
        }
        assertThat(f.journal.latest("registry")).isEmpty();
    }

    @Test void duplicateFieldsAreNotAnExceptionForOtherServices() {
        configure(Product.MCP);
        duplicateImportIds();
        assertThatThrownBy(transfer::review).hasMessageContaining("409");
    }

    @Test void changingLegacyBindingDuringReviewPreventsHandover() {
        configure(Product.SHOPIFY);
        duplicateImportIds();
        prepare();
        var issued=transfer.review();
        f.jdbc.update("UPDATE platform_managed_product_services SET railway_service_id='other' WHERE id='registry'");
        assertThatThrownBy(() -> transfer.confirm(ACTIVATE,confirmation(issued))).hasMessageContaining("409");
        assertThat(f.row().getRailwayServiceId()).isEqualTo("other");
        assertThat(f.row().getDetailsJson()).contains("old-app");
    }
}
