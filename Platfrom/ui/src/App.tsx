import { Alert, Box, Button, CircularProgress, Stack, Typography } from '@mui/material'
import { usePlatformAuth } from './auth/PlatformAuthProvider'
import { isCustomerSession } from './auth/customerSession'
import { DeskOAuthAuthorizationPage } from './pages/DeskOAuthAuthorizationPage'
import { DeskIdentitySignInPage } from './pages/DeskIdentitySignInPage'
import { CustomerIdentityLinkPage } from './pages/CustomerIdentityLinkPage'
import { CustomerAuthCallbackPage } from './pages/CustomerAuthCallbackPage'
import { CustomerAuthRecoveryPage } from './pages/CustomerAuthRecoveryPage'
import { CustomerAccountRecoveryPage } from './pages/CustomerAccountRecoveryPage'
import { Navigate, Route, Routes, useLocation } from 'react-router-dom'
import { PlatformApiError } from './api/platformApi'
import { kitSetupCode, productStartPath } from './auth/customerAuthReturn'
import { PublicProductsPage } from './pages/PublicProductsPage'
import { ExperienceKitsPublicPage } from './pages/ExperienceKitsPublicPage'
import { ExperienceKitsPage } from './pages/ExperienceKitsPage'
import { StaffCustomerWorkspacesPage, StaffExperienceKitsPage } from './pages/StaffExperienceKitsPage'
import { CustomerOnboardingPage, CustomerProductStartPage, CustomerSignInPage } from './pages/CustomerOnboardingPage'
import { AppShell } from './layout/AppShell'
import { CustomerConsoleShell } from './layout/CustomerConsoleShell'
import { CustomerResourcesPage } from './pages/CustomerResourcesPage'
import { CustomerBrainTaskRedirect } from './brain/CustomerBrainTaskRedirect'
import { CustomerAccountPage } from './pages/CustomerAccountPage'
import { CustomerSupportPage } from './pages/CustomerSupportPage'
import { SupportTeamIntakePage } from './pages/SupportTeamIntakePage'
import { CustomerDeploymentAdvanced } from './components/customer/CustomerDeploymentAdvanced'
import { ActionsPage } from './pages/ActionsPage'
import { AIWorkspacesPage } from './pages/AIWorkspacesPage'
import { BehaviorPage } from './pages/BehaviorPage'
import { BehaviorOperationsPage } from './pages/BehaviorOperationsPage'
import { HumanReviewPage } from './pages/HumanReviewPage'
import { ActivityPage } from './pages/ActivityPage'
import { AccessPage } from './pages/AccessPage'
import { ApprovalsPage } from './pages/ApprovalsPage'
import { CustomersPage } from './pages/CustomersPage'
import { DeploymentsPage } from './pages/DeploymentsPage'
import { DiagnosticsPage } from './pages/DiagnosticsPage'
import { DocumentKnowledgePage } from './pages/DocumentKnowledgePage'
import { IntegrationsPage } from './pages/IntegrationsPage'
import { KnowledgePage } from './pages/KnowledgePage'
import { MarketplacePage } from './pages/MarketplacePage'
import { InferenceServicesPage } from './pages/InferenceServicesPage'
import { ProductServicesPage } from './pages/ProductServicesPage'
import { NotificationsPage } from './pages/NotificationsPage'
import { OverviewPage } from './pages/OverviewPage'
import { PartnerPrivilegesPage } from './pages/PartnerPrivilegesPage'
import { PocPage } from './pages/PocPage'
import { ProvidersPage } from './pages/ProvidersPage'
import { PromptsPage } from './pages/PromptsPage'
import { RevisionsPage } from './pages/RevisionsPage'
import { RuntimeArtifactsPage } from './pages/RuntimeArtifactsPage'
import { InfrastructureMonitoringPage } from './pages/InfrastructureMonitoringPage'
import { BrainFleetPage } from './pages/BrainFleetPage'
import { SelfHostedUpdatesPage } from './pages/SelfHostedUpdatesPage'
import { SecurityPage } from './pages/SecurityPage'
import { PlatformLoginPage } from './pages/PlatformLoginPage'
import { PlatformDiagnosticsPage } from './pages/PlatformDiagnosticsPage'
import { ShopifyPackageProfilesPage } from './pages/ShopifyPackageProfilesPage'
import { ShopifyLaunchReadinessPage } from './pages/ShopifyLaunchReadinessPage'
import { ShopifyReadinessAuditPage } from './pages/ShopifyReadinessAuditPage'
import { ShopifyStoresPage } from './pages/ShopifyStoresPage'
import { ThinkerResolverPage } from './pages/ThinkerResolverPage'
import { UsersPage } from './pages/UsersPage'
import { VectorizationPage } from './pages/VectorizationPage'
import { VerificationPage } from './pages/VerificationPage'
import { VerificationOpsPage } from './pages/VerificationOpsPage'
import { DeploymentWorkspaceProvider } from './workspace/DeploymentWorkspaceContext'
import { SmartBrainShell } from './brain/SmartBrainShell'
import { SmartBrainPage } from './brain/SmartBrainPage'
import { brainIdFromPath, brainSignInReturn } from './brain/brainNavigation'
import { CustomerAccountShell } from './account/CustomerAccountShell'
import { accountSignInReturn, isAccountPath } from './account/accountNavigation'
import { PluginLibraryPage } from './pluginLibrary/PluginLibraryPage'
import { CustomerConsoleTheme } from './theme/CustomerConsoleTheme'
import { pluginLibraryReturn } from './auth/pluginLibraryReturn'
import { DeveloperLandingPage } from './pages/DeveloperLandingPage'
import { developerLandingHost, isDeveloperEntry, isDeveloperKit } from './developer/developerEntry'
import { useDeveloperExperience } from './developer/DeveloperExperienceProvider'

export default function App() {
  const auth = usePlatformAuth()
  const location = useLocation()
  const { developer } = useDeveloperExperience()
  const customerWorkspace = auth.session?.role === 'CUSTOMER_ADMIN'
  const Shell = brainIdFromPath(location.pathname) ? SmartBrainShell : customerWorkspace && isAccountPath(location.pathname) ? CustomerAccountShell : customerWorkspace ? CustomerConsoleShell : AppShell
  const brainReturn = brainSignInReturn(location.state?.brainReturn)
  const accountReturn = accountSignInReturn(location.state?.accountReturn)
    ?? accountSignInReturn(new URLSearchParams(location.search).get('account_return'))
  const libraryReturn = pluginLibraryReturn(location.state?.libraryReturn)
    ?? pluginLibraryReturn(new URLSearchParams(location.search).get('library_return'))

  // Identity-provider consent is available to Desk agents without Console membership.
  if (window.location.pathname === '/auth/desk/authorize') return <DeskOAuthAuthorizationPage />
  if (window.location.pathname === '/auth/desk/sign-in' || window.location.pathname.startsWith('/auth/desk/sign-in/')) return <DeskIdentitySignInPage />
  if (location.pathname === '/support/team-intake') return <SupportTeamIntakePage />
  if (window.location.pathname === '/auth/callback') return <CustomerAuthCallbackPage />
  if (window.location.pathname === '/auth/recovery') return <CustomerAuthRecoveryPage />
  if (location.pathname === '/recover-account') return <CustomerAccountRecoveryPage key="recovery-entry" />
  if (location.pathname === '/auth/account-recovery') return <CustomerAccountRecoveryPage key="recovery-confirmation" confirmation />

  const publicProduct = ['/products/platform', '/products/engage', '/products/desk'].includes(location.pathname)
    ? location.pathname.split('/')[2] as 'platform' | 'engage' | 'desk' : undefined
  const experiencePath = location.pathname.match(/^\/experiences(?:\/([a-z][a-z0-9-]{0,63}))?\/?$/)
  if (location.pathname === '/developers' || location.pathname === '/developers/'
    || location.pathname === '/' && developerLandingHost(window.location.hostname)) {
    return <DeveloperLandingPage authenticated={Boolean(auth.session?.authenticated)} />
  }
  if (location.pathname === '/' || experiencePath) {
    return <ExperienceKitsPublicPage code={experiencePath?.[1]} authenticated={Boolean(customerWorkspace && auth.session?.authenticated)} />
  }
  if (location.pathname === '/products' || publicProduct) {
    return <PublicProductsPage product={publicProduct} authenticated={Boolean(auth.session?.authenticated)} consolePath={customerWorkspace ? '/home' : '/deployments'} />
  }

  if (auth.isLoading) {
    return (
      <Box sx={{ minHeight: '100vh', display: 'grid', placeItems: 'center' }}>
        <Stack spacing={2} alignItems="center">
          <CircularProgress />
          <Typography color="text.secondary">Checking platform access…</Typography>
        </Stack>
      </Box>
    )
  }

  if (location.pathname === '/staff/sign-in') {
    if (customerWorkspace && auth.session?.authenticationMode === 'SESSION' && auth.customerConfig?.enabled) return <CustomerIdentityLinkPage />
    if (auth.session?.authenticated) return <Navigate to={brainReturn ?? libraryReturn ?? (customerWorkspace ? accountReturn ?? '/home' : '/deployments')} replace />
    return <PlatformLoginPage headerName={auth.session?.headerName ?? 'X-PLATFORM-API-KEY'}
      sessionAuthEnabled={auth.session?.sessionAuthEnabled ?? true} apiKeyAuthEnabled={auth.session?.apiKeyAuthEnabled ?? false}
      errorMessage={auth.apiKey ? 'Platform API key rejected. Please try again.' : null}
      onPasswordSubmit={auth.signInWithPassword} onApiKeySubmit={auth.setApiKey} />
  }

  const unlinkedCustomer = Boolean(auth.supabaseSession && auth.error instanceof PlatformApiError
    && auth.error.errorCode === 'CUSTOMER_IDENTITY_NOT_LINKED')
  if (unlinkedCustomer) return <CustomerOnboardingPage />

  if (location.pathname === '/sign-in' || location.pathname === '/sign-up') {
    if (auth.session?.authenticated) return <Navigate to={brainReturn ?? libraryReturn ?? (customerWorkspace ? accountReturn ?? productStartPath(location.search) : '/deployments')} replace />
    return <CustomerSignInPage register={location.pathname === '/sign-up'} />
  }

  if (auth.error) {
    return (
      <Box sx={{ minHeight: '100vh', display: 'grid', placeItems: 'center', px: 3 }}>
        <Alert severity="error" sx={{ maxWidth: 720 }}>
          {auth.error.message}
          <Button onClick={() => { void auth.signOut() }}>Return to sign in</Button>
        </Alert>
      </Box>
    )
  }

  if (auth.session?.enabled && !auth.session.authenticated) {
    const library = pluginLibraryReturn(`${location.pathname}${location.search}`)
    if (library) return <Navigate to={`/sign-in?${new URLSearchParams({ library_return: library })}`} state={{ libraryReturn: library }} replace />
    const kit = kitSetupCode(location.pathname)
    const account = isAccountPath(location.pathname) ? accountSignInReturn(`${location.pathname}${location.search}`) : null
    return <Navigate to={kit ? `/sign-in?kit=${kit}${isDeveloperKit(kit) && (developer || isDeveloperEntry(location.search)) ? '&entryPoint=DEVELOPER' : ''}` : account ? `/sign-in?${new URLSearchParams({ account_return: account })}` : `/sign-in${location.search}`}
      state={brainIdFromPath(location.pathname) ? { brainReturn: `${location.pathname}${location.search}` }
        : isAccountPath(location.pathname) ? { accountReturn: `${location.pathname}${location.search}` } : undefined} replace />
  }

  if (auth.session?.role === 'CUSTOMER_ADMIN' && !isCustomerSession(auth.session)) {
    return (
      <Box sx={{ minHeight: '100vh', display: 'grid', placeItems: 'center', px: 3 }}>
        <Stack spacing={2} sx={{ maxWidth: 620 }}>
          <Alert severity="error">Customer self-service requires a verified customer session. API-key access cannot open the customer workspace.</Alert>
          <Button variant="contained" onClick={() => { void auth.signOut() }}>Return to sign in</Button>
        </Stack>
      </Box>
    )
  }

  if (customerWorkspace && auth.session?.authenticationMode === 'SESSION' && auth.customerConfig?.enabled) {
    return <CustomerIdentityLinkPage />
  }

  if (pluginLibraryReturn(`${location.pathname}${location.search}`)) return <CustomerConsoleTheme>
    <Routes><Route path="/library/plugins/*" element={<PluginLibraryPage />} /></Routes>
  </CustomerConsoleTheme>

  return (
    <DeploymentWorkspaceProvider key={customerWorkspace ? `customer:${auth.session?.actorId}:${auth.session?.customerId}` : auth.session?.actorId ?? auth.session?.customerId ?? 'platform-operator'}>
      <Shell session={auth.session} onSignOut={auth.signOut}>
        <Routes>
          <Route path="/smart-brains/:brainId/*" element={<SmartBrainPage />} />
          <Route path="/smart-brains" element={<Navigate to="/deployments" replace />} />
          <Route path="/" element={<Navigate to={customerWorkspace ? '/home' : '/deployments'} replace />} />
          {customerWorkspace ? (
            <>
              <Route path="/home" element={<CustomerResourcesPage mode="home" />} />
              <Route path="/kits" element={<ExperienceKitsPage />} />
              <Route path="/kits/new/:code" element={<ExperienceKitsPage />} />
              <Route path="/kits/:id" element={<ExperienceKitsPage />} />
              <Route path="/start" element={<CustomerProductStartPage />} />
              <Route path="/onboarding" element={<Navigate to={productStartPath(location.search)} replace />} />
              <Route path="/deployments" element={<CustomerResourcesPage mode="deployments" />} />
              <Route path="/ai-workspaces" element={<CustomerResourcesPage mode="apps" />} />
              <Route path="/document-knowledge" element={<CustomerBrainTaskRedirect />} />
              <Route path="/integrations" element={<CustomerBrainTaskRedirect />} />
              <Route path="/human-support" element={<CustomerBrainTaskRedirect />} />
              <Route path="/human-review" element={<CustomerBrainTaskRedirect />} />
              <Route path="/revisions" element={<CustomerDeploymentAdvanced><RevisionsPage /></CustomerDeploymentAdvanced>} />
              <Route path="/actions" element={<CustomerDeploymentAdvanced><ActionsPage /></CustomerDeploymentAdvanced>} />
              <Route path="/prompts" element={<CustomerDeploymentAdvanced><PromptsPage /></CustomerDeploymentAdvanced>} />
              <Route path="/providers" element={<CustomerDeploymentAdvanced><ProvidersPage configurationOnly /></CustomerDeploymentAdvanced>} />
              <Route path="/plugins" element={<CustomerDeploymentAdvanced><MarketplacePage deploymentScoped /></CustomerDeploymentAdvanced>} />
              <Route path="/behavior" element={<Alert severity="warning">Behaviour management is not available under the customer console contract. Staff-only configuration is not exposed.</Alert>} />
              <Route path="/behavior-operations" element={<Alert severity="warning">Behaviour operations are not available under the customer console contract. No staff operation was requested.</Alert>} />
              <Route path="/notifications" element={<NotificationsPage />} />
              <Route path="/users" element={<CustomerAccountPage />} />
              <Route path="/account/*" element={<CustomerAccountPage />} />
              <Route path="/support" element={<CustomerSupportPage />} />
              <Route path="/support/requests" element={<CustomerSupportPage view="requests" />} />
              <Route path="/support/:caseId" element={<CustomerSupportPage />} />
              <Route path="*" element={<Navigate to="/deployments" replace />} />
            </>
          ) : (
            <>
              <Route path="/deployments" element={<DeploymentsPage />} />
              <Route path="/overview" element={<OverviewPage />} />
              <Route path="/activity" element={<ActivityPage />} />
              <Route path="/actions" element={<ActionsPage />} />
              <Route path="/ai-workspaces" element={<AIWorkspacesPage key={location.search}
                initialCustomerId={new URLSearchParams(location.search).get('customerId') ?? undefined}
                initialInstallationId={new URLSearchParams(location.search).get('installationId') ?? undefined} />} />
              <Route path="/behavior" element={<BehaviorPage />} />
              <Route path="/behavior-operations" element={<BehaviorOperationsPage />} />
              <Route path="/human-review" element={<HumanReviewPage />} />
              <Route path="/approvals" element={<ApprovalsPage />} />
              <Route path="/customers" element={<CustomersPage />} />
              <Route path="/customer-workspaces" element={<StaffCustomerWorkspacesPage />} />
              <Route path="/customers/:customerId/kits" element={<StaffExperienceKitsPage />} />
              <Route path="/customers/:customerId/kits/new/:code" element={<StaffExperienceKitsPage />} />
              <Route path="/customers/:customerId/kits/:id" element={<StaffExperienceKitsPage />} />
              <Route path="/access" element={<AccessPage />} />
              <Route path="/knowledge" element={<KnowledgePage />} />
              <Route path="/document-knowledge" element={<DocumentKnowledgePage />} />
              <Route path="/integrations" element={<IntegrationsPage />} />
              <Route path="/marketplace" element={<MarketplacePage />} />
              <Route path="/inference-services" element={<InferenceServicesPage />} />
              <Route path="/product-services" element={<ProductServicesPage />} />
              <Route path="/partner-privileges" element={<PartnerPrivilegesPage />} />
              <Route path="/shopify-package-profiles" element={<ShopifyPackageProfilesPage />} />
              <Route path="/shopify-launch-readiness" element={<ShopifyLaunchReadinessPage />} />
              <Route path="/shopify-readiness-audit" element={<ShopifyReadinessAuditPage />} />
              <Route path="/shopify-stores" element={<ShopifyStoresPage />} />
              <Route path="/thinker-resolver" element={<ThinkerResolverPage />} />
              <Route path="/notifications" element={<NotificationsPage />} />
              <Route path="/poc" element={<PocPage />} />
              <Route path="/prompts" element={<PromptsPage />} />
              <Route path="/providers" element={<ProvidersPage />} />
              <Route path="/security" element={<SecurityPage />} />
              <Route path="/verification" element={<VerificationPage />} />
              <Route path="/verification-ops" element={<VerificationOpsPage />} />
              <Route path="/vectorization" element={<VectorizationPage />} />
              <Route path="/revisions" element={<RevisionsPage />} />
              <Route path="/runtime-artifacts" element={<RuntimeArtifactsPage />} />
              <Route path="/infrastructure/monitoring" element={<InfrastructureMonitoringPage />} />
              {auth.session?.authenticated && auth.session.role === 'PLATFORM_ADMIN' && !auth.session.customerId &&
                <Route path="/infrastructure/brain-upgrades" element={<BrainFleetPage key={auth.session.actorId} />} />}
              {auth.installation?.mode === 'SELF_HOSTED' && auth.session?.authenticated && auth.session.role === 'PLATFORM_ADMIN' && !auth.session.customerId &&
                <Route path="/system/updates" element={<SelfHostedUpdatesPage />} />}
              <Route path="/diagnostics" element={<DiagnosticsPage />} />
              <Route path="/platform-diagnostics" element={<PlatformDiagnosticsPage />} />
              <Route path="/users" element={<UsersPage />} />
            </>
          )}
        </Routes>
      </Shell>
    </DeploymentWorkspaceProvider>
  )
}
