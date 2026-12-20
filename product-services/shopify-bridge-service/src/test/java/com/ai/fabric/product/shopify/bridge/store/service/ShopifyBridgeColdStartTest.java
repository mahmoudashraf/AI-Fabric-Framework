package com.ai.fabric.product.shopify.bridge.store.service;

import com.ai.fabric.product.shopify.bridge.billing.model.ShopifyBridgeBillingSummary;
import com.ai.fabric.product.shopify.bridge.billing.service.ShopifyBridgeBillingService;
import com.ai.fabric.product.shopify.bridge.client.platform.PlatformShopifyStoreClient;
import com.ai.fabric.product.shopify.bridge.config.ShopifyBridgeProperties;
import com.ai.fabric.product.shopify.bridge.install.repository.ShopifyInstallRecordRepository;
import com.ai.fabric.product.shopify.bridge.install.service.ShopifyInstallRecordService;
import com.ai.fabric.product.shopify.bridge.store.model.ShopifyBridgeResolvedStoreCredentials;
import com.ai.fabric.product.shopify.bridge.store.model.ShopifyBridgeSupportProfileSummary;
import com.ai.fabric.product.shopify.bridge.webhook.model.ShopifyWebhookSubscriptionTopicStatusSummary;
import com.ai.fabric.product.shopify.bridge.webhook.service.ShopifyWebhookSubscriptionService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

/** Fresh local store. All Platform, billing and Shopify calls stop at the test boundary. */
@DataJpaTest(showSql = false)
@Import(ShopifyInstallRecordService.class)
class ShopifyBridgeColdStartTest {
    private static final String SHOP = "transfer.example.test";
    private static final String TOPIC = "APP_SCOPES_UPDATE";

    @Autowired private ShopifyInstallRecordRepository records;
    @Autowired private ShopifyInstallRecordService installs;
    @Autowired private EntityManager entityManager;
    private final PlatformShopifyStoreClient platform = mock(PlatformShopifyStoreClient.class);
    private final ShopifyBridgeBillingService billing = mock(ShopifyBridgeBillingService.class);
    private final ShopifyWebhookSubscriptionService webhooks = mock(ShopifyWebhookSubscriptionService.class);
    private ShopifyBridgeSupportReadinessService readiness;

    @BeforeEach
    void emptyBridge() {
        assertThat(records.count()).isZero();
        readiness = new ShopifyBridgeSupportReadinessService(platform, installs, billing, webhooks,
            mock(ShopifyBridgeProperties.class));
        when(platform.getSupportProfile(SHOP)).thenReturn(new ShopifyBridgeSupportProfileSummary(
            "Support", "support@example.test", null, null, null, true));
    }

    @Test
    void rebuildsInstallAndChecksExistingWebhookWithoutReinstallOrBillingWrites() {
        when(platform.resolveCredentialMaterial(SHOP)).thenReturn(new ShopifyBridgeResolvedStoreCredentials(
            "synthetic", null, null, null, "read_orders,read_products", false));
        when(webhooks.inspectTopicStatus(SHOP, "synthetic", TOPIC)).thenReturn(
            new ShopifyWebhookSubscriptionTopicStatusSummary(TOPIC, null, "READY", null, null, null, null));
        var plan = mock(ShopifyBridgeBillingSummary.class);
        when(plan.tierKey()).thenReturn("ELITE");
        when(plan.status()).thenReturn("ACTIVE");
        when(billing.summarizeForShop(SHOP, "synthetic")).thenReturn(plan);

        var summary = readiness.summarizeForShop(SHOP);
        assertThat(summary.installStatus()).isEqualTo("INSTALLED");
        assertThat(summary.orderLookupSupported()).isTrue();
        assertThat(summary.allOrdersScopeGranted()).isFalse();
        assertThat(summary.billingTier()).isEqualTo("ELITE");
        assertThat(summary.appScopesUpdateWebhookReady()).isTrue();
        entityManager.flush();
        entityManager.clear();
        var local = installs.findByShopDomain(SHOP).orElseThrow();
        assertThat(local.scopesText()).isEqualTo("read_orders,read_products");
        assertThat(local.appScopesUpdateWebhookReady()).isTrue();
        assertThat(local.accessTokenSecretRef()).isNull();
        assertThat(local.billingTierKey()).isNull();
        assertThat(local.activeSubscriptions()).isEmpty();
        assertThat(records.count()).isOne();
        verify(platform).resolveCredentialMaterial(SHOP);
        verify(platform).getSupportProfile(SHOP);
        verify(webhooks).inspectTopicStatus(SHOP, "synthetic", TOPIC);
        verify(billing).summarizeForShop(SHOP, "synthetic");
        verifyNoMoreInteractions(platform, billing, webhooks);
    }

    @Test
    void missingStoreCredentialsCannotRecreateInstallationOrGrantOrderAccess() {
        when(platform.resolveCredentialMaterial(SHOP)).thenThrow(new IllegalStateException("missing"));
        var summary = readiness.summarizeForShop(SHOP);
        assertThat(summary.installStatus()).isEqualTo("UNKNOWN");
        assertThat(summary.orderLookupSupported()).isFalse();
        assertThat(summary.grantedScopes()).isEmpty();
        assertThat(records.count()).isZero();
        verifyNoInteractions(webhooks);
    }
}
