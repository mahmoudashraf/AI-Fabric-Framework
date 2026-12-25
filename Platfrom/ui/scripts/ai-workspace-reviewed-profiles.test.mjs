import assert from 'node:assert/strict'
import { createHash } from 'node:crypto'
import { readFile } from 'node:fs/promises'
import test from 'node:test'
import ts from 'typescript'

const source = await readFile(new URL('../src/pages/aiWorkspaceReviewedProfiles.ts', import.meta.url), 'utf8')
const compiled = ts.transpileModule(source, {
  compilerOptions: { target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.ESNext },
}).outputText
const { specialistChatUrl, resolveReviewedWorkspaceProfiles, resolveSelfHostedWorkspaceProfiles, reviewedWorkspaceRequest } = await import(
  `data:text/javascript;base64,${Buffer.from(compiled).toString('base64')}`,
)

test('signed-in chat launcher uses only the active assigned private site', () => {
  const app = { connectionProfileCode: 'private-specialist-chat', connectionMode: 'backend-mediated-private-runtime',
    deliveryMode: 'embedded', status: 'ACTIVE', ready: true, releaseId: 'release', assignmentRevision: 'rev',
    allowedOrigins: ['https://owner.example.test:18443'] }
  assert.equal(specialistChatUrl(app), 'https://owner.example.test:18443/engage')
  for (const overrides of [{ connectionMode: 'public-runtime-anonymous' }, { connectionProfileCode: 'shopify-storefront-bridge' },
    { ready: false }, { deliveryMode: 'standalone' }, { status: 'DRAFT' }, { releaseId: null }, { assignmentRevision: null },
    { allowedOrigins: ['http://owner.example.test'] }, { allowedOrigins: ['https://owner.example.test/a'] },
    { allowedOrigins: ['https://owner.example.test', 'https://other.test'] }, { allowedOrigins: ['not a url'] }]) {
    assert.equal(specialistChatUrl({ ...app, ...overrides }), null)
  }
})

function canonical(value) {
  if (Array.isArray(value)) return `[${value.map(canonical).join(',')}]`
  if (value !== null && typeof value === 'object') {
    return `{${Object.keys(value).sort().map(key => `${JSON.stringify(key)}:${canonical(value[key])}`).join(',')}}`
  }
  return JSON.stringify(value)
}

function pin(kind, value) {
  return `${kind}:${createHash('sha256').update(canonical(value)).digest('hex')}`
}

function installation() {
  return {
    installationId: 'approved-workspace', customerId: 'customer-one', displayName: 'Support workspace',
    experiencePackCode: 'generic-workspace', experiencePackVersion: '1.2.0',
    connectionMode: 'backend-mediated-private-runtime', connectionProfileCode: 'reviewed-private',
    connectionProfileVersion: '2.0.0', connectionConfiguration: { integration: 'approved-support' },
    deliveryMode: 'standalone', interactionPolicy: 'login-required',
    authProfileCode: 'supabase', authProfileVersion: '1.0.0',
    authConfiguration: { projectUrl: 'https://auth.example.test', publishableKey: 'public-test', methods: ['email-password'] },
    configuration: {
      app: { assistantLabel: 'Support AI' },
      page: { rootSelector: '#support', maxChars: 2500 },
      toolGroups: [{ scope: 'default', label: 'Support', tools: [{ id: 'help', query: 'Help me' }] }],
      requestContext: { customContext: { '2': 'second', '10': 'tenth' } },
      presentation: { capabilities: { details: true } },
      theme: { primaryColor: '#176d61', darkMode: true },
    },
  }
}

function offerFor(item) {
  const { theme, ...configuration } = item.configuration
  const pins = [
    ['INTERACTION_PROFILE_ID', pin('workspace', {
      packCode: item.experiencePackCode, packVersion: item.experiencePackVersion,
      connectionMode: item.connectionMode.replaceAll('-', '_').toUpperCase(), connectionProfileCode: item.connectionProfileCode,
      connectionProfileVersion: item.connectionProfileVersion, deliveryMode: item.deliveryMode.replaceAll('-', '_').toUpperCase(),
      connectionConfiguration: item.connectionConfiguration, configuration,
    })],
    ['THEME_PROFILE_ID', pin('theme', theme ?? null)],
    ['AUTH_PROFILE_ID', pin('auth', {
      profileCode: item.authProfileCode, profileVersion: item.authProfileVersion,
      interactionPolicy: item.interactionPolicy.replaceAll('-', '_').toUpperCase(), configuration: item.authConfiguration,
    })],
  ]
  return {
    id: 'support-offer', entitlement: { customerId: 'customer-one', status: 'ACTIVE' },
    workspaceProfiles: [],
    settings: [
      ...pins.map(([setting, id]) => ({ setting, type: 'CHOICE', maxLength: 100, allowedValues: [id] })),
      { setting: 'APP_TITLE', type: 'TEXT', maxLength: 120, allowedValues: [] },
    ],
  }
}

function publishedProfile(item = installation()) {
  const { theme, ...configuration } = item.configuration
  return {
    id: 'support-standard', label: 'Reviewed support experience',
    interaction: {
      packCode: item.experiencePackCode, packVersion: item.experiencePackVersion,
      connectionMode: item.connectionMode.replaceAll('-', '_').toUpperCase(),
      connectionProfileCode: item.connectionProfileCode, connectionProfileVersion: item.connectionProfileVersion,
      deliveryMode: item.deliveryMode.replaceAll('-', '_').toUpperCase(),
      connectionConfiguration: structuredClone(item.connectionConfiguration), configuration: structuredClone(configuration),
    },
    theme: structuredClone(theme),
    authentication: {
      profileCode: item.authProfileCode, profileVersion: item.authProfileVersion,
      interactionPolicy: item.interactionPolicy.replaceAll('-', '_').toUpperCase(),
      configuration: structuredClone(item.authConfiguration),
    },
  }
}

function approvePublishedProfile(offer, definition) {
  offer.workspaceProfiles = [definition]
  for (const [setting, kind, payload] of [
    ['INTERACTION_PROFILE_ID', 'workspace', definition.interaction],
    ['THEME_PROFILE_ID', 'theme', definition.theme],
    ['AUTH_PROFILE_ID', 'auth', definition.authentication],
  ]) {
    const rule = offer.settings.find(item => item.setting === setting)
    rule.allowedValues = [...new Set([...rule.allowedValues, pin(kind, payload)])]
  }
  return offer
}

const input = {
  consumerId: 'support-customer', displayName: '  My support app  ', appSlug: 'support-app',
  customDomains: ['support.example.test'], allowedOrigins: [], rowVersion: 9,
}

function localCatalogue() {
  return {
    assetsReady: true, assetStatus: 'Ready',
    experiencePacks: [{ code: 'generic-workspace', version: '1.0.0', enabled: true }],
    connectionProfiles: [{ code: 'runtime-anonymous-direct', version: '1.0.0', mode: 'public-runtime-anonymous', handler: 'direct-public-runtime', enabled: true }],
    authenticationProfiles: [{ code: 'none', version: '1.0.0', enabled: true }],
  }
}

test('first self-hosted app resolves a real generic catalogue choice without an offer or existing app', async () => {
  const catalog = localCatalogue(), before = structuredClone(catalog)
  const [profile] = await resolveSelfHostedWorkspaceProfiles(catalog, 'customer-one', [])
  assert.equal(profile.id, 'self-hosted:knowledge')
  assert.equal(profile.label, 'Answer questions')
  const request = reviewedWorkspaceRequest(null, profile, { ...input, rowVersion: undefined })
  assert.equal(request.experiencePackCode, 'generic-workspace')
  assert.equal(request.experiencePackVersion, '1.0.0')
  assert.equal(request.connectionMode, 'public-runtime-anonymous')
  assert.equal(request.connectionProfileCode, 'runtime-anonymous-direct')
  assert.equal(request.connectionProfileVersion, '1.0.0')
  assert.equal(request.interactionPolicy, 'public')
  assert.equal(request.authProfileCode, 'none')
  assert.equal(request.authProfileVersion, '1.0.0')
  assert.deepEqual(request.authConfiguration, {})
  assert.deepEqual(request.connectionConfiguration, {})
  assert.deepEqual(request.configuration, { app: { assistantLabel: 'Company knowledge' }, capabilities: { currentPage: false, handover: false } })
  assert.equal(request.consumerId, input.consumerId)
  assert.equal(request.deliveryMode, 'standalone')
  assert.equal(request.appSlug, input.appSlug)
  assert.equal('rowVersion' in request, false)
  assert.deepEqual(catalog, before)
  assert.deepEqual(await resolveReviewedWorkspaceProfiles(null, 'customer-one', []), [], 'SaaS gains no invented starter')
})

test('local creation never invents missing, disabled, unsupported or wrong-mode catalogue entries', async () => {
  assert.deepEqual(await resolveSelfHostedWorkspaceProfiles(null, 'customer-one', []), [])
  for (const mutate of [catalog => { catalog.assetsReady = false },
    ...['experiencePacks', 'connectionProfiles', 'authenticationProfiles'].flatMap(key => [
      catalog => { catalog[key] = [] }, catalog => { catalog[key][0].enabled = false },
      catalog => { catalog[key][0].version = '99.0.0' },
    ]),
    catalog => { catalog.connectionProfiles[0].mode = 'backend-mediated-private-runtime' },
    catalog => { catalog.connectionProfiles[0].handler = 'private-backend-adapter' },
    catalog => { catalog.authenticationProfiles[0].code = 'supabase' }]) {
    const catalog = localCatalogue(); mutate(catalog)
    assert.deepEqual(await resolveSelfHostedWorkspaceProfiles(catalog, 'customer-one', []), [])
  }
})

test('local catalogue changes do not replace existing owned app configurations or include foreign apps', async () => {
  const owned = installation(), foreign = { ...installation(), customerId: 'foreign', installationId: 'foreign-app' }
  for (const catalog of [null, localCatalogue(), { ...localCatalogue(), assetsReady: false }]) {
    const profiles = await resolveSelfHostedWorkspaceProfiles(catalog, 'customer-one', [owned, foreign])
    const saved = profiles.find(profile => profile.id === owned.installationId)
    assert.ok(saved)
    assert.deepEqual(saved.configuration.configuration, owned.configuration)
    assert.deepEqual(saved.configuration.authConfiguration, owned.authConfiguration)
    assert.equal(saved.configuration.experiencePackVersion, owned.experiencePackVersion)
    assert.equal(profiles.some(profile => profile.id === foreign.installationId), false)
  }
})

test('the local generic choice uses the normal independent standalone and website delivery requests', async () => {
  const [profile] = await resolveSelfHostedWorkspaceProfiles(localCatalogue(), 'customer-one', [])
  const original = structuredClone(profile)
  const standalone = reviewedWorkspaceRequest(null, profile, input)
  const website = reviewedWorkspaceRequest(null, profile, { ...input, deliveryMode: 'embedded', allowedOrigins: ['https://company.test'] })
  assert.equal(standalone.consumerId, website.consumerId)
  assert.deepEqual(standalone.allowedOrigins, [])
  assert.equal(website.appSlug, undefined)
  assert.deepEqual(website.customDomains, [])
  assert.deepEqual(website.allowedOrigins, ['https://company.test'])
  assert.deepEqual(website.configuration, standalone.configuration)
  website.configuration.app.assistantLabel = 'Website assistant'
  assert.deepEqual(profile, original)
  assert.equal(standalone.configuration.app.assistantLabel, 'Company knowledge')
  assert.throws(() => reviewedWorkspaceRequest(null, profile, { ...input, appSlug: '' }), /address/)
  assert.throws(() => reviewedWorkspaceRequest(null, profile, { ...input, deliveryMode: 'embedded' }), /HTTPS website origin/)
})

test('local UI entry reuses scoped saves and connection tools without requiring SaaS catalogue reads', async () => {
  const page = await readFile(new URL('../src/pages/AIWorkspacesPage.tsx', import.meta.url), 'utf8')
  const resources = await readFile(new URL('../src/pages/CustomerResourcesPage.tsx', import.meta.url), 'utf8')
  assert.match(page, /const selfHosted = auth\.installation\?\.mode === 'SELF_HOSTED'/)
  assert.match(page, /enabled: customerScopeLocked && !selfHosted && Boolean\(customerId\)/)
  assert.match(page, /queryFn: \(\) => selfHosted \? resolveSelfHostedWorkspaceProfiles\(catalog \?\? null, customerId, installations\)/)
  assert.match(page, /: resolveReviewedWorkspaceProfiles\(reviewedOffer \?\? null, customerId, installations\)/)
  assert.match(page, /label=\{selfHosted && editing === 'new' \? 'App purpose' : 'Experience configuration'\}/)
  assert.match(page, /Visitors can ask this Brain without signing in/)
  assert.match(page, /await prepareCommand\(/)
  assert.match(page, /<CustomerEngageConnectionPanel/)
  assert.match(page, /createAIWorkspaceInstallation\(customerId, payload, operationKey\)/)
  assert.match(resources, /const offersEnabled = mode !== 'apps' \|\| installation\?\.mode !== 'SELF_HOSTED'/)
  assert.match(resources, /enabled: offersEnabled/)
  assert.match(resources, /\(offersEnabled && offers\.isPending\)/)
  assert.match(resources, /offers=\{offersEnabled \? .* : \[\]\}/)
})

test('slug guidance consumes actual installation domain without a vendor fallback or config edits', async () => {
  const page = await readFile(new URL('../src/pages/AIWorkspacesPage.tsx', import.meta.url), 'utf8')
  const controller = await readFile(new URL('../../backend/src/main/java/com/ai/fabric/platform/backend/selfhosted/InstallationController.java', import.meta.url), 'utf8')
  assert.ok(!page.includes('apps.loomai.pro'))
  assert.match(page, /Creates <slug>\.\$\{auth\.installation\.engage\.baseDomain\}/)
  assert.match(controller, /new EngageConfiguration\(workspaces\.standaloneBaseDomain\(\)\)/)
  assert.match(controller, /CacheControl\.noStore\(\)/)
  assert.match(controller, /record EngageConfiguration\(String baseDomain\)/)
})

test('matches the server structured pins without replacing optional configuration or versions', async () => {
  const original = installation()
  const before = structuredClone(original)
  const offer = offerFor(original)
  const profiles = await resolveReviewedWorkspaceProfiles(offer, 'customer-one', [original])
  assert.equal(profiles.length, 1)
  assert.equal(profiles[0].interactionProfileId, offer.settings[0].allowedValues[0])
  const request = reviewedWorkspaceRequest(offer, profiles[0], input)
  assert.deepEqual(request.configuration, original.configuration)
  assert.deepEqual(request.connectionConfiguration, original.connectionConfiguration)
  assert.deepEqual(request.authConfiguration, original.authConfiguration)
  assert.equal(request.experiencePackVersion, '1.2.0')
  assert.equal(request.connectionProfileVersion, '2.0.0')
  assert.equal(request.displayName, 'My support app')
  assert.equal(request.rowVersion, 9)
  assert.deepEqual(request.customDomains, ['support.example.test'])
  assert.deepEqual(original, before)
  request.configuration.page.maxChars = 500
  assert.equal(profiles[0].configuration.configuration.page.maxChars, 2500)
  assert.equal(original.configuration.page.maxChars, 2500)
})

test('owned configurations remain available after changes from their bootstrap defaults', async () => {
  const original = installation()
  const offer = offerFor(original)
  const changed = [structuredClone(original), structuredClone(original), structuredClone(original)]
  changed[0].configuration.page.maxChars = 1800
  changed[1].configuration.theme.darkMode = false
  changed[2].authConfiguration.methods.push('magic-link')
  changed.forEach((item, index) => { item.installationId = `owned-${index}` })
  const profiles = await resolveReviewedWorkspaceProfiles(offer, 'customer-one', changed)
  assert.equal(profiles.length, 3)
  assert.deepEqual(profiles[0].configuration.configuration, changed[0].configuration)
  assert.deepEqual(profiles[1].configuration.configuration.theme, changed[1].configuration.theme)
  assert.deepEqual(profiles[2].configuration.authConfiguration, changed[2].authConfiguration)
})

test('never takes payloads or entitlements from a different customer', async () => {
  const original = installation()
  const offer = offerFor(original)
  assert.deepEqual(await resolveReviewedWorkspaceProfiles(offer, 'customer-one', [
    { ...original, customerId: 'customer-two' },
  ]), [])
  assert.deepEqual(await resolveReviewedWorkspaceProfiles(offer, 'customer-two', [original]), [])
  assert.equal((await resolveReviewedWorkspaceProfiles({
    ...offer, entitlement: { ...offer.entitlement, status: 'REVOKED' },
  }, 'customer-one', [original])).length, 1)
})

test('opaque IDs with no available payload do not produce invented defaults', async () => {
  assert.deepEqual(await resolveReviewedWorkspaceProfiles(offerFor(installation()), 'customer-one', []), [])
  const offer = offerFor(installation())
  offer.settings[0].type = 'TEXT'
  assert.equal((await resolveReviewedWorkspaceProfiles(offer, 'customer-one', [installation()])).length, 1)
})

test('preserves absent theme and extra approved fields rather than adding form defaults', async () => {
  const original = installation()
  delete original.configuration.theme
  const offer = offerFor(original)
  const [profile] = await resolveReviewedWorkspaceProfiles(offer, 'customer-one', [original])
  assert.ok(profile)
  const request = reviewedWorkspaceRequest(offer, profile, input)
  assert.equal('theme' in request.configuration, false)
  assert.deepEqual(request.configuration.requestContext, original.configuration.requestContext)
  assert.deepEqual(request.configuration.toolGroups, original.configuration.toolGroups)
  assert.equal('detailBasePath' in request.configuration.presentation, false)
})

test('app updates use the execution name contract rather than bootstrap offer restrictions', async () => {
  const original = installation()
  const offer = offerFor(original)
  const [profile] = await resolveReviewedWorkspaceProfiles(offer, 'customer-one', [original])
  const changed = structuredClone(offer)
  changed.settings[0].allowedValues = []
  assert.equal(reviewedWorkspaceRequest(changed, profile, input).displayName, 'My support app')
  assert.throws(() => reviewedWorkspaceRequest(offer, profile, { ...input, displayName: ' ' }), /app name/)
  assert.throws(() => reviewedWorkspaceRequest(offer, profile, { ...input, displayName: 'a'.repeat(256) }), /app name/)
  const title = offer.settings.find(rule => rule.setting === 'APP_TITLE')
  title.type = 'CHOICE'
  title.allowedValues = ['Approved app']
  assert.equal(reviewedWorkspaceRequest(offer, profile, input).displayName, 'My support app')
  assert.equal(reviewedWorkspaceRequest(offer, profile, { ...input, displayName: 'Approved app' }).displayName, 'Approved app')
})

test('one deployment supports standalone and embedded installations without mutating either configuration', async () => {
  const original = installation()
  const offer = offerFor(original)
  const [profile] = await resolveReviewedWorkspaceProfiles(offer, 'customer-one', [original])
  const before = structuredClone(profile)
  const standalone = reviewedWorkspaceRequest(offer, profile, input)
  const embedded = reviewedWorkspaceRequest(offer, profile, { ...input,
    deliveryMode: 'embedded', allowedOrigins: ['https://www.example.test'], rowVersion: undefined,
  })
  assert.equal(standalone.consumerId, embedded.consumerId)
  assert.equal(standalone.deliveryMode, 'standalone')
  assert.equal(standalone.appSlug, input.appSlug)
  assert.deepEqual(standalone.allowedOrigins, [])
  assert.equal(embedded.deliveryMode, 'embedded')
  assert.equal(embedded.appSlug, undefined)
  assert.deepEqual(embedded.customDomains, [])
  assert.deepEqual(embedded.allowedOrigins, ['https://www.example.test'])
  assert.equal('rowVersion' in embedded, false)
  assert.deepEqual(standalone.configuration, embedded.configuration)
  assert.deepEqual(standalone.authConfiguration, embedded.authConfiguration)
  assert.deepEqual(profile, before)
  embedded.configuration.toolGroups[0].label = 'Website only'
  assert.equal(standalone.configuration.toolGroups[0].label, 'Support')
  assert.equal(original.configuration.toolGroups[0].label, 'Support')
})

test('an embedded app can seed a standalone app while each channel keeps its own origins', async () => {
  const original = installation()
  original.deliveryMode = 'embedded'
  const offer = offerFor(installation())
  const [profile] = await resolveReviewedWorkspaceProfiles(offer, 'customer-one', [original])
  assert.ok(profile)
  const request = reviewedWorkspaceRequest(offer, profile, { ...input, deliveryMode: 'standalone',
    allowedOrigins: ['https://website.example.test'], rowVersion: undefined })
  assert.equal(request.deliveryMode, 'standalone')
  assert.deepEqual(request.allowedOrigins, [])
  assert.equal(request.appSlug, 'support-app')
  assert.deepEqual(request.configuration.toolGroups, original.configuration.toolGroups)
})

test('delivery requires a supported channel and its required installation fields', async () => {
  const original = installation()
  const offer = offerFor(original)
  const [profile] = await resolveReviewedWorkspaceProfiles(offer, 'customer-one', [original])
  assert.throws(() => reviewedWorkspaceRequest(offer, profile, { ...input, deliveryMode: 'both' }), /supported delivery/)
  assert.throws(() => reviewedWorkspaceRequest(offer, profile, { ...input, deliveryMode: 'embedded' }), /HTTPS website origin/)
  assert.throws(() => reviewedWorkspaceRequest(offer, profile, { ...input, appSlug: '' }), /address/)
  assert.equal(reviewedWorkspaceRequest(null, profile, input).consumerId, input.consumerId)
})

test('owned configurations work without a current bootstrap offer, while foreign installations stay excluded', async () => {
  const original = installation()
  const profiles = await resolveReviewedWorkspaceProfiles(null, 'customer-one', [original,
    { ...original, customerId: 'customer-two', installationId: 'foreign' }])
  assert.equal(profiles.length, 1)
  assert.equal(profiles[0].id, original.installationId)
  assert.deepEqual(reviewedWorkspaceRequest(null, profiles[0], input).configuration, original.configuration)
})

test('creates the first app from published normalized profiles with no existing installations', async () => {
  const item = installation()
  item.connectionMode = 'public-runtime-anonymous'
  item.connectionProfileCode = 'runtime-anonymous-direct'
  item.connectionConfiguration = {}
  item.interactionPolicy = 'public-with-protected-capabilities'
  const definition = publishedProfile(item)
  const before = structuredClone(definition)
  const offer = approvePublishedProfile(offerFor(item), definition)
  const [choice] = await resolveReviewedWorkspaceProfiles(offer, 'customer-one', [])
  assert.ok(choice)
  assert.equal(choice.id, 'offer:support-standard')
  assert.equal(choice.label, definition.label)
  const request = reviewedWorkspaceRequest(offer, choice, { ...input, rowVersion: undefined })
  assert.equal(request.connectionMode, 'public-runtime-anonymous')
  assert.equal(request.deliveryMode, 'standalone')
  assert.equal(request.interactionPolicy, 'public-with-protected-capabilities')
  assert.equal(request.experiencePackVersion, item.experiencePackVersion)
  assert.equal(request.connectionProfileVersion, item.connectionProfileVersion)
  assert.deepEqual(request.configuration, item.configuration)
  assert.deepEqual(request.authConfiguration, item.authConfiguration)
  assert.equal('rowVersion' in request, false)
  request.configuration.toolGroups[0].label = 'Changed locally'
  assert.deepEqual(definition, before)
})

test('keeps owned choices alongside published choices without ID collisions', async () => {
  const item = installation()
  const definition = publishedProfile(item)
  definition.id = item.installationId
  const offer = approvePublishedProfile(offerFor(item), definition)
  const choices = await resolveReviewedWorkspaceProfiles(offer, 'customer-one', [item])
  assert.deepEqual(choices.map(choice => choice.id), [`offer:${item.installationId}`, item.installationId])
  assert.deepEqual(choices[0].configuration, choices[1].configuration)
})

test('accepts an explicit published null theme with the existing canonical no-theme pin', async () => {
  const definition = publishedProfile()
  definition.theme = null
  const offer = approvePublishedProfile(offerFor(installation()), definition)
  const [choice] = await resolveReviewedWorkspaceProfiles(offer, 'customer-one', [])
  assert.ok(choice)
  assert.equal(choice.themeProfileId, pin('theme', null))
  const request = reviewedWorkspaceRequest(offer, choice, input)
  assert.equal(request.configuration.theme, null)
  const { theme, ...configuration } = request.configuration
  assert.deepEqual(configuration, definition.interaction.configuration)
  assert.equal(definition.theme, null)
})

test('preserves canonical public authentication without rewriting its origin, key, or method list', async () => {
  const item = installation()
  item.connectionMode = 'public-runtime-authenticated'
  item.connectionProfileCode = 'runtime-authenticated-direct'
  item.connectionConfiguration = {}
  item.authConfiguration = {
    projectUrl: 'https://auth.example.test', publishableKey: 'sb_publishable_UI_FIXTURE',
    methods: ['email-password', 'magic-link'],
  }
  const definition = publishedProfile(item)
  const offer = approvePublishedProfile(offerFor(item), definition)
  const [choice] = await resolveReviewedWorkspaceProfiles(offer, 'customer-one', [])
  assert.ok(choice)
  const request = reviewedWorkspaceRequest(offer, choice, input)
  assert.deepEqual(request.connectionConfiguration, {})
  assert.equal(canonical(request.authConfiguration), canonical(definition.authentication.configuration))
  assert.equal(choice.authProfileId, pin('auth', {
    profileCode: request.authProfileCode, profileVersion: request.authProfileVersion,
    interactionPolicy: request.interactionPolicy.replaceAll('-', '_').toUpperCase(),
    configuration: request.authConfiguration,
  }))
})

test('direct runtime connections reject nonempty configuration even when approved pins match', async () => {
  for (const connectionMode of ['public-runtime-anonymous', 'public-runtime-authenticated']) {
    const item = installation()
    item.connectionMode = connectionMode
    item.connectionProfileCode = connectionMode === 'public-runtime-anonymous'
      ? 'runtime-anonymous-direct' : 'runtime-authenticated-direct'
    item.connectionProfileVersion = '1.0.0'
    item.interactionPolicy = connectionMode === 'public-runtime-anonymous'
      ? 'public-with-protected-capabilities' : 'login-required'
    item.connectionConfiguration = { ignored: 'must not be silently dropped by the registry' }
    const definition = publishedProfile(item)
    const offer = approvePublishedProfile(offerFor(item), definition)
    assert.deepEqual(await resolveReviewedWorkspaceProfiles(offer, 'customer-one', []), [])
    assert.deepEqual(await resolveReviewedWorkspaceProfiles({ ...offer, workspaceProfiles: [] }, 'customer-one', [item]), [])
  }
})

test('verifies each published pin independently, not the profile ID or label', async () => {
  const item = installation()
  const definition = publishedProfile(item)
  const offer = approvePublishedProfile(offerFor(item), definition)
  for (const mutate of [
    profile => { profile.interaction.configuration.page.maxChars = 1800 },
    profile => { profile.theme.darkMode = false },
    profile => { profile.authentication.configuration.methods.push('magic-link') },
  ]) {
    const changed = structuredClone(offer)
    mutate(changed.workspaceProfiles[0])
    assert.deepEqual(await resolveReviewedWorkspaceProfiles(changed, 'customer-one', []), [])
  }
})

test('rejects nested interaction themes, including null, even with matching approved pins', async () => {
  for (const nestedTheme of [null, { primaryColor: '#176d61', darkMode: true }]) {
    const definition = publishedProfile()
    definition.interaction.configuration.theme = nestedTheme
    const offer = approvePublishedProfile(offerFor(installation()), definition)
    assert.deepEqual(await resolveReviewedWorkspaceProfiles(offer, 'customer-one', []), [])
  }
})

test('rejects unsafe or malformed published payloads even if their hashes are listed', async () => {
  for (const mutate of [
    profile => { profile.interaction.consumerId = 'foreign-consumer' },
    profile => { profile.interaction.connectionMode = 'UNSUPPORTED_MODE' },
    profile => { delete profile.interaction.packVersion },
    profile => { profile.interaction.connectionConfiguration.apiKey = 'not-public' },
    profile => { profile.interaction.configuration.requestContext.client_secret = 'not-public' },
    profile => { profile.authentication.configuration.serviceRoleKey = 'not-public' },
    profile => { profile.authentication.configuration.publishableKey = 'sb_secret_not-public' },
    profile => { profile.authentication.configuration.methods = ['javascript:alert(1)'] },
    profile => { profile.theme = [] },
    profile => { profile.secret = 'not-public' },
    profile => { profile.label = { unsafe: 'not a label' } },
  ]) {
    const definition = publishedProfile()
    mutate(definition)
    const offer = approvePublishedProfile(offerFor(installation()), definition)
    assert.deepEqual(await resolveReviewedWorkspaceProfiles(offer, 'customer-one', []), [])
  }
})

test('does not allow extra request properties to overwrite reviewed payloads', async () => {
  const item = installation()
  const offer = approvePublishedProfile(offerFor(item), publishedProfile(item))
  const [choice] = await resolveReviewedWorkspaceProfiles(offer, 'customer-one', [])
  const request = reviewedWorkspaceRequest(offer, choice, {
    ...input, configuration: { unsafeOverride: true }, authConfiguration: { secret: 'not-public' },
    customerId: 'foreign-customer', experiencePackVersion: 'unreviewed',
  })
  assert.deepEqual(request.configuration, item.configuration)
  assert.deepEqual(request.authConfiguration, item.authConfiguration)
  assert.equal(request.experiencePackVersion, item.experiencePackVersion)
  assert.equal('customerId' in request, false)
})
