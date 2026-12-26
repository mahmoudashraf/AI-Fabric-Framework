# LoomAI Self Hosted Platform Assessment and Implementation Plan

Date: 1 December 2026\
Updated: 16 December 2026 for published Docker releases and rollback\
Status: Connected single-server core journey implemented and verified locally; distribution and live-rollout gates remain open\
Scope: An independently operated LoomAI installation on another company's infrastructure\
Evidence baseline: repository inspection at `fe617fe571883251a99398aa09c62a7fe9d52e81`, including identified uncommitted AWS-storage work

## 1 Executive Decision

**Planned extension, 19 December 2026:** [010.83, external Platform PostgreSQL, AWS cost and Brain recovery](010_83_PLATFORM_DATABASE_AWS_SELF_INSTALL_AND_BRAIN_RECOVERY_PLAN.md) proposes a managed database default for new server installs, with an explicit local option. Brain state and vectors stay on the Coolify host. This is not a change to the current release or to existing installations.

**Approved installation shape, 1 December 2026.** One installation on one company-owned Linux server includes local Coolify, LoomAI Console/API and their supporting services. The same server is registered as the Brain deployment destination. Customers create, configure, publish and operate Brains in LoomAI Console; Coolify works behind that interface. Use separate containers within one managed installation, not a separate server or one oversized container. Local Docker qualification must pass before any separately approved live rollout. Existing LoomAI deployments, infrastructure sizes, cloud permissions and repository visibility remain unchanged.

**Desk boundary clarified by the owner, 2 December 2026.** LoomAI Desk remains a LoomAI-hosted SaaS product, not part of this installation. Do not package a Desk service, database or identity provider. Optional human handoff connects to an explicitly authorized hosted Desk workspace. Core Brain creation, AI assistance, knowledge and Engage must work without Desk; local Desk portability is not a release gate.

**Feasible, but requires a platform installation, not the runtime image alone.** The original gap was an independently bootstrapped control plane with its local dependencies. The implementation now proves that connected core path locally, including Coolify, identity, Brain publication, knowledge answers and configured assistance. A published distribution, clean-host deployment and operational release qualification remain the next gates. [E01-E06]

The recommended product is **LoomAI Self Hosted**: one versioned Docker distribution, one guided installation, the existing Console, locally owned identity and data, and no LoomAI-imposed limit on Smart Brain definitions or running environments. Actual concurrent capacity still depends on the customer's hardware and provider accounts. Existing hosted LoomAI customers retain their current quotas and policies.

**Self-hosting does not technically require open-sourcing our runtime.** A suitable distribution licence can permit customers to run proprietary images. However, a genuinely open-source, Coolify-like edition needs source and clear licences for the complete usable community path, not only the framework or the runtime. The licence choice requires a separate owner decision and legal review before publication. This assessment does not relicense anything. [S01-S04]

**Recommended direction:** prepare the self-hosted distribution first, then release a genuinely usable community core under an approved licence. Apache-2.0 is the recommended adoption-oriented option if broad reuse is the goal; AGPL-3.0 is an alternative if reciprocal source obligations matter more. Paid services can remain managed hosting, integration, support and clearly separated enterprise capabilities. No per-Brain fee or forced expiry is needed in the self-hosted community core.

### Current implementation and qualification

The owner approved the single-server implementation and local Docker qualification after the initial assessment. The assessment baseline in sections 3 and 13 describes the code inspected before this work, not a statement that those gaps remain unchanged.

Implemented locally: server-owned installation mode, one-time local setup, separate administrator and workspace-owner identities, independent customer sessions, an explicit unlimited environment policy, same-host target separation, installation-owned catalogue and Brain creation, native Coolify registration, company-key usage admission with finite budgets, encrypted new secret writes, scoped mounted uploads, and fresh configured-assistant lifecycle support. Hosted SaaS remains the default and keeps its current quota, identity and placement rules.

The distribution workbench is `infra/self-hosted`. It includes a Docker-only administrator launcher, pinned Coolify/supporting images, lean backend packaging and one isolated whole-server Docker lab. Application images are local qualification builds, not a published community release. Ordinary workloads do not receive the host Docker socket.

The local control plane started on fresh PostgreSQL through schema 252. Both native targets were registered, a real local workspace owner signed in, and bidirectional checks against two known-real customer Brains denied access to foreign drafts, releases, secrets and storage bindings. Forty actual access checks now include the real uploaded document and unchanged indexed contents. The setup token cannot bootstrap a second time. SaaS retains its existing commercial allowance; the independent installation reports an explicit unbounded allowance.

Native Coolify publication, runtime and connector provisioning, managed PostgreSQL, mounted upload, discovery, approval and indexing have passed. The actual published Brain answered both fictional policy facts and cited the uploaded document. A separate configured assistant Brain passed real Quick edit and Autonomous draft writes, retained history and did not publish or deploy the edited customer draft. These are real local provider calls and saved-state checks, not mocked responses.

Qualification also corrected four deployment contracts: Coolify 4.7.9 directory mounts, purpose-specific provider credentials, decryption for detached JDBC authority reads, and verification of the generated authoring workflow. Fresh authoring keys now use the required 32-byte base64 encoding. The local test runtime adds the installation CA without changing its framework JARs; chain and hostname verification remain enabled.

The first generic Engage app was created through the normal Console, explicitly bound to the verified release, domain-verified and activated. Real anonymous chat returned the approved facts and citation at desktop and phone widths. The source dialog opens and dismisses normally, and source presentation preserves approved content without displaying infrastructure ownership metadata. Independent screenshot pixel checks reject blank captures. The self-hosted domain path recognizes only the installer-owned wildcard namespace and exact server address, requires real healthy HTTPS, and preserves normal public-domain checks for SaaS/custom domains. The public qualification source is limited to one explicitly approved fictional document and index version; the original private source remains private.

Restart comparisons retained installation identity, encryption/signing keys, saved drafts, assistant history and indexed manifests. The trusted Docker-only installer image also ran its real verifier against the installation. Ordinary application containers never receive its Docker socket. This proves the connected local core path, not a clean-VM boot, backup restore, public release, load capacity or optional vector/object-storage profiles. No Desk container was installed.

Record final images and customer-journey results in `verification-support/self-hosted-platform/README.md`; do not infer them from health checks or mocked browser tests. Company SMTP/SSO, backup restore, signed public distribution and disconnected/local-model operation remain separate gates. Optional hosted Desk connectivity needs its own integration qualification, not Desk portability. No live rollout, server resize, licence change or repository publication is authorized by this local implementation approval.

## 2 The Product Boundary

The installation must own its Console, backend, catalogue, users, workspaces, configuration, publication, target verification, keys, databases, uploads, indexes and customer-facing Engage delivery. It must continue those core operations without contacting `console.loomai.pro`, `api.loomai.pro`, LoomAI's Supabase project or our Coolify controller.

Hosted Desk is an optional external service, not a core dependency. When enabled, the operator explicitly authorizes the Desk workspace and approves the conversation data sent for human support. Desk users, tickets, agent assignment and Desk storage remain in the SaaS service. Disabling that connection must not prevent local AI operation.

There are three different products and they must not be confused:

- **Additional LoomAI worker:** another machine controlled by the existing LoomAI control plane. This is already supported, but is not an independent platform. [E02]
- **Customer-hosted Brain export:** a published Brain runs elsewhere, while LoomAI remains its configuration and assignment control plane. This is already qualified for a bounded provider/dependency set. [E01]
- **Self-hosted LoomAI platform:** the company owns an independent control plane and can create, configure, publish, operate and remove additional Brains itself. This is the proposed work.

The initial supported deployment should be one company-owned Linux/amd64 installation with local Coolify provisioning. Keep workspace isolation even when the first installation has only one company. Kubernetes, active-active control planes and an entirely air-gapped model stack are later qualification tracks, not prerequisites for the first connected self-hosted edition.

## 3 What Exists and What Is Missing

This section retains the pre-implementation assessment baseline. Use the implementation status above and the verification notes for current results.

**Strong foundations already present.** Backend, Console, runtime, connector, standalone Engage, Desk, MCP gateway and Operations have container/build assets. The runtime image can execute runtime, connector and source-sync roles separately. Existing document indexing runs inside the runtime, so documents do not inherently need another source-sync container. Existing target/version/authority contracts must be reused. [E01, E03-E06, E13-E15]

**Not yet a distribution.** The worker bootstrap explicitly does not install the whole platform. The runtime's simple development Compose example enables development defaults and is not a production installer. Our real export bundle is safer but only covers one Brain. No inspected release assembles the full independent platform, initializes it, registers its local runtime catalogue and proves the complete customer journey on a clean machine. [E01-E04]

**Cloud assumptions remain.** Configuration defaults and UI links reference our Supabase project, public domains, app suffix, core-service records, support contact and provider destinations. A domain substitution alone does not replace identity, resource authority, billing admission or data storage. [E07-E09, E17]

**Unlimited is not currently a selectable policy.** The environment quota uses an integer limit; the edit API accepts 0 to 1000. Setting 0 does not mean unlimited. The normal managed-target funding path also rejects general `CUSTOMER_KEY`; that mode is currently qualified through the special customer-hosted export contract. Neither is solved safely with a frontend switch. [E10-E11]

**One host for both environments needs a real change.** Current customer placement requires staging and production to use distinct trusted servers. Some internal runtime/connector aliases include the Brain ID but not the target. The proposed single-host edition must explicitly support separated environments on one company server and prevent alias collisions; setting both server IDs to the same value currently fails the placement guard. [E19]

**Important security packaging gap.** General Platform secrets are currently assigned directly to a TEXT entity field. The inspected path does not establish application-level encryption. Scope checks and masked responses are useful, but must not be described as encryption at rest. [E12]

The pending guided customer AWS wizard is uncommitted work, not an already available on-premises storage backend. It currently relies on a LoomAI backend AWS principal. It is optional to this plan and must not become an installation prerequisite.

## 4 Licence and Source Strategy

**Closed self-hosted distribution.** Customers receive images, installation files, permitted deployment rights, update terms and operational documentation. Runtime source need not be published solely to permit this deployment. Do not market this as open source. Third-party redistribution and source-offer obligations still require review.

**Open-source community edition.** Publish the source needed to build and operate the included Console, backend, runtime, connector, Engage shell/widget, installation tools and required product modules. Include an independently usable catalogue. Optional proprietary extensions must be clearly identified; an unavailable private module must not secretly be required to build the advertised community core. The current runtime depends on product budget modules, so their inclusion or separation is part of this decision. [E03, E05-E06]

**Licence choice.** Apache-2.0 is a permissive option and Coolify currently publishes under it. AGPL-3.0 includes additional source-offer obligations for modified network-served software. Neither is a licence that bans commercial use; a business-use restriction should not be called OSI open source. These are product options for counsel to qualify, not legal advice or a compatibility conclusion about every dependency. [S01-S04]

**Release blocker in this repository.** The root LICENSE is a framework-oriented dual-licence summary containing an abbreviated Apache text and a placeholder enterprise licence link. Product parent POMs describe private/closed services; the standalone workspace package declares UNLICENSED. These signals do not define a reliable complete-platform distribution grant. [E05-E06, E16]

Before release, produce a component-to-licence inventory, full applicable licence texts, NOTICE files, SPDX/SBOM output, contributor ownership checks, third-party asset/weight terms and any required source offers. Review the actual pinned object store, vector backends, evaluation/OCR dependencies and model weights. Do not assume our licence overrides theirs.

Publish from a reviewed clean distribution repository or subtree. Do not make this entire working monorepo/history public: it contains private operational materials, customer proposals, personal content and unrelated demos. Scan current files, build layers and history; rotate any exposed credentials. Do not rewrite existing history or force-push as part of this plan without separate approval. Trademark and optional commercial services are separate from source-code permissions.

## 5 Docker Packaging

**One installable product, multiple containers.** Docker recommends separation of service concerns. A single large container containing the platform, databases, provisioner and every Brain would couple failures, upgrades, permissions and resource allocation. It also cannot sensibly represent an expanding number of isolated Brain workloads. [S05-S06]

Deliver a versioned release containing an installer, Compose definitions, an installation manifest, image digests, signatures/verification material, an environment example, licence notices, SBOMs, backup/restore instructions and upgrade tooling. Prebuild images in CI; the customer's serving host should not need Maven, npm, GitHub checkout or source builds.

The initial distribution has these logical units:

- Edge ingress and customer-owned TLS routing.
- Existing Console and Platform backend, with local configuration/catalogue assets.
- Platform PostgreSQL and persistent installation secrets.
- Qualified local object storage and, for the production document profile, a supported durable vector backend.
- Local Coolify controller and its official pinned supporting stack, not an assumed single-container controller.
- Standalone Engage delivery and locally served widget/experience assets.
- A system Build with AI Brain installed using the same verified runtime lifecycle.
- Optional local MCP gateway, Operations/metrics and dataset-sync services, enabled when the selected products require them. Desk is excluded from local images and services; it remains optional external SaaS.
- Dynamically created Brain runtime/connector services and their actual persistent data dependencies.

All required images can be listed in one release manifest even when optional profiles are not started. A genuinely disconnected installation additionally needs an image archive or local registry, packaged catalogue/assets, permitted model files and a separately tested offline update path. An image tarball alone does not remove network dependencies.

Local backend packaging copies the current JAR and checksum-verified workspace assets into a lean image, excluding the old build/source layers. Keep private material out of published images; inventory runtime OCR/evaluation dependencies, permissions and licences. [E03-E04]

The Docker-only `loomai` administrator launcher supports `install`, `start`, `stop`, `status`, `bootstrap`, `provisioner`, `register` and `verify`. It requires reviewed immutable images and private absolute configuration/state paths. Repeats preserve identity and data. A signed public release download remains pending; the launcher is not an LLM capability.

## 6 Target Architecture

![Proposed independent LoomAI installation](assets/010_79_onprem_architecture.png)

The company's Console talks to its own Platform API. That API owns users, workspaces, catalogue, publication, runtime authority and local deployment records. It asks its own Coolify installation to provision signed, pinned images. Each Brain retains its own configured authority and data scope. Do not combine many Brains into a single mutable runtime to save memory without a separate framework/runtime isolation design.

Reuse local PostgreSQL work queues and document indexing. Keep Lucene data on persistent per-runtime storage; qualify an optional shared vector server using separate owned namespaces/credentials. A shared database server can be evaluated later, but sharing the Platform database credential with Brains is never an acceptable optimization. Initially follow the existing qualified data-service provisioning model rather than inventing a new database allocator.

The deployment control plane has high host privilege. Keep Coolify's management API/SSH authority away from Brain containers and the AI assistant. Do not mount the host Docker socket into ordinary platform workloads or exported Brains. A local Coolify administrator's management rights must be explicit; they are not ordinary workspace-member or LLM permissions. Docker daemon access is a privileged trust boundary. [S07]

## 7 Unlimited Brains and Resource Policy

Unlimited means **no LoomAI commercial count ceiling**, not infinite CPU, RAM, disk, requests or model tokens. Draft definitions are cheap relative to running environments. Staging and production are distinct active workloads for capacity planning.

The implemented server-owned policy uses `SAAS` and `SELF_HOSTED` installation modes, separate from account type and the retired developer presentation profile. Self-hosted environment limits are explicitly nullable, with null meaning unbounded; hosted defaults remain unchanged. The actual local API and Console have qualified this representation.

In SELF_HOSTED mode, default the commercial environment limit to unbounded. Preserve optional administrator-set per-workspace limits and capacity admission. Do not implement unlimited as 0 or a huge magic number. Extend the backend summary/API and UI to represent unbounded explicitly, while retaining occupancy reporting and deletion protection. Reuse the existing transactional checks; do not create a parallel quota system. [E10]

Keep existing SaaS limits unchanged. Preserve developer staging-only rules on imported existing resources; define ordinary unrestricted self-hosted templates for new Brains rather than silently altering old resource policy. Upgrades retain the same environment identity.

Keep request rate limits, upload limits, action consent, tenant/source permissions, write receipts, cancellation, workflow deadlines and configurable model budgets. Unlimited Brains must not accidentally become unlimited autonomous loops or unlimited provider spending. BYO cloud models still incur the customer's provider charges; local models still consume their compute.

Show measured capacity and queued/stopped workloads in instance administration. Publish host minimums only after measurement. Size with control-plane reserve plus runtime/connector/database/indexing demand and model memory, not a promise of a fixed Brain count based on an idle test. Do not purchase or resize infrastructure during implementation without approval.

The current optional Operations assessment can proceed when the service is unavailable, even in its ENFORCE mode. Do not present it as an already fail-closed hardware guarantee. Define the self-hosted allocation policy explicitly: bounded provisioning concurrency, real per-container limits, controller headroom and clear unavailable-capacity warnings. If a hard admission mode is offered, implement and test its unavailable-data behavior separately without stopping already-serving Brains merely because monitoring is down. [E22]

## 8 Required Workstreams

**Framework versus product work.** No new LLM reasoning, specialist, action or retrieval algorithm is identified as a prerequisite. Reuse the current framework's trust and execution contracts. Most changes belong to Platform installation/provisioning/identity, runtime configuration and product-service packaging. Runtime or framework dependencies may still need modular licensing/build changes. If qualification exposes a genuine framework capability gap, describe and review that bounded change separately; do not redesign the AI loop merely to relocate hosting.

### W1 Installation policy and catalogue

Introduce the server-owned installation mode and capabilities response. Use one Console/backend codebase, not a forked product. Filter SaaS purchase/offer mechanics through explicit installation policy without granting authority through UI hiding. Bundle approved templates, model/provider metadata, plugin manifests, source capabilities and reproducible bootstrap data. Remove production customer/service IDs from a fresh installation path.

Supply locally owned, usable Kit offers/entitlements through the existing setup contracts. Removing the hosted store must not leave customer creation blocked by an absent offer, or bypass normal resource authorization to compensate.

Historical Flyway migrations contain hosted bootstrap data. Do not rewrite their released checksums. Add an idempotent self-hosted reconciliation/bootstrap step that disables only explicitly identified hosted seed records and registers local services/targets. Validate fresh and upgraded databases, including a rule that no reconciliation changes customer-created resources.

### W2 Local identity and ownership

First-admin setup now uses a one-time installation token and closes after bootstrap. It creates a real local workspace and customer admin, not a fake Supabase identity. The independent local sign-in/session/logout path is qualified in the actual Console; the hosted SaaS customer path continues to use Supabase. Invitation, recovery and corporate SSO remain separate work. [E08-E09]

Customer login uses `platform.auth.customer-supabase` and an online `/auth/v1/user` verification, whereas `platform.auth.supabase` configures a separate Partner identity path. Changing the Partner issuer settings alone will not migrate customer access. Keep instance administration and workspace membership distinct; creating a local workspace administrator should open the normal customer workspace, not impersonate a customer using a global admin token. [E23]

Offer local invitation/password recovery with customer SMTP or an explicit host-admin recovery procedure. Do not report email as sent without delivery evidence. Add configurable OIDC for corporate SSO as a subsequent track; do not force a complete self-hosted Supabase stack into the minimal install simply for authentication.

Retain workspace roles, exact ownership and delegated access. LoomAI employees have no automatic access to the company installation. Optional vendor support must be an explicit, audited, revocable grant and must explain its network/data access.

### W3 Local provisioning and capacity

Use the existing Coolify provider first. Register the company's controller, destinations, registry source and target profiles through the installer. Support internal DNS/private network endpoints with trusted local registration and CA configuration. Do not turn off general SSRF protections or use a development-only insecure endpoint flag in production.

Add an administrator-only target/connection creation or import service for installation; the inspected target API currently lists, checks and patches existing profiles. Validate actual native server/destination membership rather than inserting fictional verification records. [E20]

Introduce explicit single-host placement policy only for the self-hosted edition. Include target identity in new on-prem service aliases, networks, data names and callback routing, preserving existing per-target keys and volume isolation. Same-host staging/production is logical separation, not physical failure isolation or HA. Leave hosted SaaS's distinct-server placement rule and current deployments unchanged. [E19]

Preserve normal publish -> apply -> verify -> Engage assignment and owned-resource cleanup. Bootstrapping a system Brain is an authorized installation operation, not permission to fabricate APPLIED_VERIFIED receipts. A new direct-Docker scheduler or Kubernetes provider is not needed for the first release.

### W4 Local authority and provider usage

Generate installation-owned issuers, audiences, signing keys, service keys and encryption material. Replace remote policy, broker, artifact and callback URLs with the local equivalents. Keep all runtime checks; independence must not be implemented with ALLOW_ALL or permissive development identities.

Extend provider-usage admission for genuinely new self-hosted managed targets using company-owned keys. The current CUSTOMER_KEY exception is export-specific; do not label every local managed target an external export or use TEAM_AUTHORIZED as a blanket financial bypass. Preserve recorded SaaS funding contracts and customer usage on upgrades. Local provider budgets and receipts can still protect the customer's costs without a LoomAI-funded entitlement. [E11]

The existing funded provider adapter also restricts the supported OpenAI endpoint/configuration. A private OpenAI-compatible gateway or local model therefore needs a qualified provider execution/accounting path, not merely a different base URL or disabled budget guard. Ship connected BYO inference first; add local inference under its own compatibility and quality gate. [E24]

### W5 Local knowledge and integrations

Provide a default document upload path that does not need LoomAI's AWS account. Reuse qualified mounted-file upload/indexing where the managed-target contract supports it, or add a narrow S3-compatible local-storage adapter. Select and qualify the pinned storage implementation before promising versioning, SSE or IAM semantics. The existing AWS bucket/IAM provisioning adapter is not automatically a local S3 service.

For the first production managed-target profile, prefer qualified local S3-compatible storage plus a supported durable vector backend. Current managed production rejects mounted document folders, and document validation requires durable vector configuration. A mounted-folder/Lucene export proof is not proof that the same combination works as an ordinary managed production target. Extending that combination would be a separate, explicitly tested policy change, not an installer toggle. [E21]

Keep advanced BYO S3 and customer AWS as optional connections using that installation's credentials and trust principal. Preserve upload -> preparation -> preview -> approval -> indexing -> retrieval; no vector copying on promotion and no automatic public approval.

REST actions, managed Tasks, specialists, workflows and MCP tools must target company-owned services with the same existing authentication and write-confirmation policies. Locally deploy the MCP gateway/broker needed by a selected capability; do not silently forward secrets to LoomAI-hosted gateways. External OAuth/webhooks, Shopify or WhatsApp remain optional integrations with their own network/provider setup, not offline promises.

### W6 Local Build with AI and Hosted Desk

Install the configured assistant Brain from the existing template and profile bindings, publish it, deploy it locally and verify it before enabling Build with AI. Its local capabilities call the local Platform API. Do not restore a direct generation shortcut or copy our hosted assistant's identity, grants or test allowance. [E14]

The current install endpoint adopts an existing Coolify service and expects initialized budget state. Add the missing fresh-install creation/initialization sequence; do not assume this endpoint alone provisions a new assistant. Provider setup and manual publication must work before the assistant can assist with its own future configuration. [E25]

Keep page-aware context, API/document imports, Quick edit, Autonomous, source scope, real draft saves, review/diff, cancellation and normal manual editing after AI. Assistant scope remains requested draft work, not infrastructure administration or automatic publication. If no model is configured, show a setup action and keep manual configuration usable.

Local support answers use the installed resources and approved guides. Human support is optional LoomAI Desk SaaS; do not install Desk locally or replace its SaaS identity system. Its current activation expects a hosted Supabase-authenticated owner, so a local Console session is not automatically a hosted Desk identity or authorization. Hosted workspace linking requires a scoped connection flow rather than copied agent sessions or fabricated identities. [E13, E27]

Qualify the optional connection separately: exact installation/workspace/app binding, scoped revocable credentials, authorized conversation and user mapping, authenticated handoff/status delivery, tickets, agent replies and return to AI. Send only approved support data, never installation keys or the entire knowledge index. Do not invent callback reachability on a private network; choose and test a supported outbound or authenticated inbound delivery path. Missing, revoked or unavailable Desk leaves local AI usable and reports human support as unavailable. This integration is not yet qualified and does not block the core release.

### W7 Local Engage and user experience

Serve the branded standalone app, widget loader, manifests, experience assets and identity endpoints locally. Use the company's domains, origin policies, cookies, CSP, WebSocket/streaming proxy settings and certificate trust. App URLs must not default to `apps.loomai.pro` in this mode. [E07, E17]

Engage's built-in authentication profiles currently cover anonymous and Supabase cases. Corporate/local end-user login needs an explicit supported profile or trusted application-identity integration; changing a login URL is not proof of arbitrary OIDC compatibility. Qualify authorization propagation for authenticated business actions separately from Console login. [E26]

Reuse Home, Kits, Brain navigation, existing configuration pages, Engage setup and account management. Add focused installation setup and instance administration, not another global customer redesign. Hide or replace hosted pricing, staging-only developer offers, upgrade/payment links and Mo/Calendly components through installation configuration; retain real configuration and operational actions. Do not reinstate the rejected global developer profile or 010.65 redesign.

### W8 Secrets and enterprise operations

Add a versioned encryption-at-rest path for stored Platform secrets, preserving references, deployment/target ownership and old rows through an explicit migration. Keep the installation master key outside the database; back it up separately and qualify key rotation. Docker Compose secret mounts improve delivery, but do not alone encrypt a database or every file on disk. [E12, S08]

Supply local audit logs, readiness/health, resource metrics, retention, alert integrations and redacted diagnostics. Reuse the Operations service and host collector where appropriate; do not export telemetry, prompts or documents to LoomAI by default. Cloud models/rerankers receive only the explicitly configured authorized context, with the data destination visible.

Back up local Platform/Brain databases, source files, indexes or reconstructible manifests, model files where licensed, and installation keys. Desk databases and ticket retention remain the hosted service's responsibility, not the local backup set. Restore to a clean host and prove ownership, sessions, chat history, decryption and reindexing. Named volumes alone are not backups. Pin compatible image/schema versions; database rollback is not automatically safe just because an older image starts.

### W9 Release engineering and supply chain

Produce digest-pinned images, signed release manifests, checksums, SBOMs and documented vulnerability handling. Support anonymous public pulls for public community images or explicit customer registry credentials/mirrors for licensed distributions. New installation must not need a developer's personal GitHub token.

Qualify installation, idempotent repeat, update, interrupted update, backup/restore and explicit uninstall on a clean Linux machine. Preserve data by default; destructive removal requires strong confirmation. A controller restart must not automatically start archived demos or recreate deleted Brains.

### W10 Published Docker releases and reversible maintenance (16 December 2026)

**Local result:** Signed images in a private Docker lab passed installation,
1.0.0 to 1.1.0 upgrade, interrupted and failed update recovery, and manual
rollback to 1.0.0. Two Brains, including the one published after the upgrade,
retained their configuration and test data. See
`verification-support/self-hosted-platform/RELEASE_VERIFICATION.md` for evidence,
including the first-start retry. External distribution and a full-server
restore with deployed Brain workloads remain separate release gates.

Ship one versioned product, not a source checkout. A supported Linux/amd64
Docker host runs a short-lived installer. Publish installer, Platform, Console,
Engage and runtime images to an OCI registry; use the pinned upstream services
in the same release contract. No Desk image, vendor credentials, developer
GitHub token, or customer data in those images. A private registry is sufficient.
Public distribution remains subject to the separate licence and release gates.

1. Build once. Capture registry manifest digests, runtime capabilities, build
   provenance and component inventory. Sign the versioned release descriptor.
   The administrator verifies trust before granting the installer Docker access.
2. Install by version. Pull the exact images, check ownership, storage, ports,
   SSH and local placement, bootstrap once, register the runtime and verify.
   Persist company identity, keys and data outside replaceable containers.
3. System > Updates is a self-hosted administrator view. Show installed and
   staged versions, changes and rollback availability. Prepare a command only;
   browsers, the API and Brains never receive Docker management authority.
4. Check updates before applying. Refuse unsupported transitions, take a private
   backup, replace changed application services only and verify readiness,
   installation identity, registration, schema and active image digests. Retain
   a durable recovery record across interruptions. Keep Coolify, databases,
   existing Brain runtimes, assignments, uploads and indexes in place.
5. Roll back compatible software against the current data, never by silently
   restoring an old database. Require a tested compatibility declaration; block
   irreversible transitions. Disaster restoration is separate from rollback.
   Existing Brain upgrades stay explicit through their normal release workflow.
6. Acceptance: use an isolated local registry and a clean Docker installation,
   two distinct releases, a real owner-created Brain, a non-empty configuration,
   data written after upgrading and a failed-update recovery. Verify both sets
   of data after rollback and compare persistent identities. Qualify populated
   installations separately; do not infer document or chat quality from health.

## 9 Installation and Customer Journey

1. Company administrator obtains a pinned release and verifies it.
2. Installer checks the supported host, available capacity, ports, DNS/CA needs and existing Docker/Coolify conflicts. It does not overwrite an existing installation or modify unrelated workloads.
3. Administrator configures the local Console address, optional app domain, first-admin token, storage and provider choice. External model access and optional telemetry remain explicit.
4. Installer starts local services, records stable installation identity, creates the workspace and imports the qualified catalogue.
5. Administrator supplies an organization-owned model key or configures a qualified local model. The system assistant is installed and genuinely verified.
6. A workspace user chooses a Kit or standalone Brain, configures it manually or through Build with AI, uploads documents, connects APIs/MCP and checks connections.
7. User publishes and tests staging, then chooses production through the normal verified lifecycle. A self-hosted workspace is not blocked at the third Brain/environment solely by a commercial count limit.
8. User brands Engage, installs the website widget or opens the company's standalone app, and tests real end-user identity and actions.
9. Administrator manages local access, capacity, backups, updates and optional support delegation from the same installation.

## 10 Delivery Sequence

**Gate A Product and licence decision.** Approve closed self-hosted versus genuine community source, included products, licence boundaries and the absence of per-Brain commercial quotas. Deliver a legal/component inventory and distribution allowlist. No licence files or repository visibility change before approval.

**Gate B Independent local control plane.** Implement installation policy, bootstrap identity/workspace/catalogue, unbounded quota representation and local provider-usage admission. Deliver a clean local Console that can create and publish several Brains with all LoomAI-hosted endpoints blocked. Manual setup must work before the assistant is deployed.

**Gate C Complete core product.** Integrate local Coolify, local document storage, runtime authority, artifact/registry delivery, local Engage and the configured assistant Brain. Deliver one real Brain from empty setup through API docs, documents, staging, production and an Engage answer/action. Include Quick edit and Autonomous regression checks.

**Gate D Optional integrations and profiles.** Qualify hosted Desk handoff/ticketing, local MCP, source synchronization, Operations/metrics, corporate identity and selected vector/rerank providers. Desk stays SaaS and is not included in the image archive. A failed optional connection/profile must not disable the core; UI reports the missing setup honestly. No excluded product is advertised as working merely because another product is installed.

**Gate E Distribution hardening.** Complete encryption, signed release manifest, least-privilege secret delivery, network tests, upgrade/restore and source/licence publication checks. Run the installer on a new company-like VM, not only on the development machine. Publish a measured support matrix and operating guide.

**Gate F Disconnected and scale tracks.** Add local-model quality qualification, offline registries/assets/dependencies, company CA/proxy handling and a network-isolated acceptance run. Separately assess HA, Kubernetes, ARM64 and optimized shared data services. Do not hold the connected single-host release hostage to these expansions, and do not label it air-gapped before this gate passes.

The phases are ordered by prerequisites, not a committed calendar estimate. Produce a delivery estimate after Gate B's clean-install spike exposes bootstrap and provisioning gaps. This is a productization workstream, not a one-Dockerfile task.

## 11 Acceptance Contract

- **Independent installation:** a new supported Linux host starts from the signed release without Git checkout, Maven/npm builds, our Supabase or our Coolify controller.
- **No hosted dependency:** block LoomAI domains and hosted identity, then create users/workspaces, configure, publish, apply, index, run Tasks and use Engage. Approved company model/API destinations may remain reachable in the connected test; full no-egress testing requires the local-model profile.
- **Unlimited policy:** create at least ten Brain drafts and test a third distinct running environment on a suitably sized fixture. Test both staging and production, optional local quota enforcement, stopped-resource accounting, deletion protection and unchanged SaaS two-environment behavior. A ten-Brain test is not an infinite-capacity claim.
- **Assistant as product proof:** create a fresh generic Harbor-like Brain using API documentation and uploaded policy files. Verify actions, knowledge, behaviour, Tasks, MCP where enabled, Quick edit/Autonomous, actual save receipts and user review. Avoid dealership-only hidden instructions.
- **Customer outcome:** obtain a grounded answer with a document citation; execute a READ action; test a confirmed WRITE and a WRITE allowed without confirmation by its actual policy; do not replay uncertain/successful writes.
- **Isolation:** a known second workspace/user cannot read the first Brain, documents, secrets, history, actions or metrics. If hosted Desk is connected, ticket and conversation access also stays scoped to the linked workspace and authorized user. A different installation's assertions and stale target credentials fail.
- **Local networking:** validate private registered targets and company CA trust without weakening user-supplied URL/import SSRF checks, origin enforcement or TLS verification.
- **Single-host environments:** run the same Brain's staging and production simultaneously; prove distinct aliases, callbacks, stores and authority, with no cross-target routing. Retest the unchanged SaaS distinct-server guard. Use metadata tests to prove there is no hidden 1000-environment policy ceiling, not an unsupported hardware load claim.
- **Optional hosted Desk:** handover/return, assigned agent, My requests, agent replies, revocation, connection failure and cross-workspace denial pass before advertising human support. With Desk disabled or disconnected, core AI still works and no Desk service starts locally. Local MCP auth/import/execution passes separately for selected supported modes.
- **Operations:** restart the host, restore a clean installation from backup and upgrade one release. Retain definitions, active assignments, uploaded files, indexes/history, secret decryption and usage records. Unrelated workloads stay unchanged.
- **Release honesty:** screenshots, service health and receipt evidence distinguish installed, published, applied, verified, indexed and model-quality outcomes. No success is inferred solely from container startup.

## 12 Owner Decisions and Responsibilities

**Decide before public distribution:** whether the distribution is truly open source or closed self-hosted; community licence and complete included component set; connected-first scope versus a separately funded air-gap track; and the commercial support/update promise. Desk is already decided: optional LoomAI-hosted SaaS, excluded from local installation and not a core launch gate. Local implementation/testing is already approved. Recommended distribution defaults remain a genuine usable community core, Apache-2.0 subject to review, no commercial Brain count cap, local Coolify first, connected BYO models first and optional paid support.

**LoomAI implementation work:** packaging, installation/bootstrap, portable authority/identity, catalogue, unbounded quota policy, local usage admission, local storage and Engage, assistant installation, optional product profiles, security hardening, CI and evidence/runbooks.

**Company/operator inputs:** a supported server or VM, capacity and network policy, domains/certificates or company CA, model/provider choice and credentials, business API/MCP access, optional SMTP/IdP, backup destination, nominated administrators and approved maintenance windows. Obtain approval for any infrastructure purchase or resize; unlimited licensing does not make infrastructure free.

**Do not change in this planning task:** production deployments, AWS identities or the pending AWS permission route, SaaS quota defaults, framework reasoning/prompt behaviour, repository visibility or licensing. This document does not close the earlier AWS upload qualification.

## 13 Repository Evidence

Paths are relative to the repository root. Lines identify the inspected implementation or contract, not a claim that every optional feature is deployed.

- E01 `Final_Documentation/Development_Guides/CUSTOMER_HOSTED_SMART_BRAINS.md`, product contract and operations boundaries: one exported Brain, hosted control plane retained, separate source-sync role, frozen authority and qualified limits.
- E02 `infra/coolify/deployment-host/README.md:3`: worker-only scope; local lab and native Coolify compatibility evidence.
- E03 `ai-infrastructure-module/ai-fabric-runtime/Dockerfile:16`: prebuilt runtime, connector and source-sync roles; private budget-module build dependency; OCR/evaluation image contents.
- E04 `Platfrom/backend/Dockerfile:1` and `Platfrom/ui/Dockerfile:1`: current images, packaged assets and backend source/build-tool inclusion.
- E05 `ai-infrastructure-module/pom.xml:14`: deployable services described as private, consuming public framework artifacts.
- E06 `ai-fabric-product/pom.xml:14`: closed product-module boundary and included budget/vectorization modules.
- E07 `Platfrom/backend/src/main/resources/application.yml:42`: assistant, hosted AWS storage, Supabase, core-service/public-domain and provider defaults.
- E08 `Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/security/service/PlatformIdentityService.java:59` and `:107`: local bootstrap/session support and linked-customer Supabase restrictions.
- E09 `Platfrom/ui/src/auth/PlatformAuthProvider.tsx:126`: separate local staff and Supabase customer sign-in paths.
- E10 `Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/deployment/service/CustomerEnvironmentQuotaService.java:40`: transactional occupancy/admission and integer 0-1000 edit API.
- E11 `Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/deployment/budget/ProviderUsageModeResolver.java:30`: general admission, export-specific CUSTOMER_KEY treatment and unsupported general mode.
- E12 `Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/secret/entity/PlatformSecretEntity.java:20` and `secret/service/PlatformSecretService.java:126`: TEXT secret storage and direct assignment; scoped resolution at `:104`.
- E13 `product-services/loomai-desk-service/src/main/resources/application.yml:46`: required service/encryption/Supabase identity configuration; email is optional.
- E14 `Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/assistant/AuthoringBrainBindingService.java:46` and `ManagedAssistantController.java:8`: verified configured assistant binding and administrator install endpoint.
- E15 `product-services/mcp-execution-gateway-service/src/main/resources/application.yml:20` and `product-services/deployment-operations-service/README.md`: separately configured MCP and Operations services.
- E16 `LICENSE:1`, `:22`, `:57`; `workspace-apps/standalone-ai-workspace/package.json:26`: incomplete licence summary, placeholder terms and unlicensed private workspace metadata.
- E17 `Platfrom/ui/deploy/container/server.mjs:12`, `:65`; `Platfrom/ui/src/integrationTeam.ts:1`; `components/kits/kitModels.ts:39`: some runtime URL configurability alongside hardcoded public contact/app links.
- E18 `ai-infrastructure-module/ai-fabric-runtime/docker-compose.yml:15`: development-only permissive example; not a production full-platform installer.
- E19 `Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/customerselfservice/service/CustomerTargetPlacementService.java:152` and `deployment/service/CoolifyDeploymentProvider.java:3240`: current distinct-server guard and Brain-scoped internal aliases.
- E20 `Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/deployment/web/DeploymentProviderOperationsController.java:54`: existing target administration; add a real local creation/import path.
- E21 `Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/deployment/service/DeploymentDraftValidationService.java:931` and `CoolifyDeploymentProvider.java:1022`: managed document vector requirements and production mounted-folder restriction.
- E22 `Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/deployment/operations/DeploymentOperationsService.java:65`: optional capacity assessment failure behavior.
- E23 `Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/config/CustomerSupabaseAuthProperties.java:7` and `security/service/CustomerSupabaseUserVerifier.java:39`: actual customer configuration prefix and online user verification.
- E24 `Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/deployment/budget/ProviderUsageRuntimeConfiguration.java:29`: supported funded-provider configuration and endpoint restrictions.
- E25 `Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/assistant/ManagedAssistantRuntime.java:70`: existing-service adoption and budget preconditions, not full fresh installation.
- E26 `Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/aiworkspace/service/AIWorkspaceAuthenticationProfileRegistry.java:46`: current Engage authentication profile set.
- E27 `Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/desk/DeskActivationService.java:202`: provider-specific customer-owner activation gate.

## 14 External References

Primary sources checked on 1 December 2026. Licence choices require component-specific legal review.

- S01 [OSI Open Source Definition](https://opensource.org/osd): source, redistribution, modification and non-discrimination requirements.
- S02 [Apache License 2.0](https://www.apache.org/licenses/LICENSE-2.0): actual licence text, not this repository's abbreviated placeholder.
- S03 [GNU AGPL version 3](https://www.gnu.org/licenses/agpl-3.0.html): licence text including modified network-service source offers.
- S04 [Coolify licence](https://github.com/coollabsio/coolify/blob/main/LICENSE) and [self-hosted installation](https://coolify.io/docs/start-with-self-hosted): precedent for a locally operated control plane and guided installation.
- S05 [Docker multiple processes guidance](https://docs.docker.com/engine/containers/multi-service_container/): separate service concerns rather than one application-wide super-container.
- S06 [Docker Compose production guidance](https://docs.docker.com/compose/how-tos/production/): production configuration, restart and deployment practices.
- S07 [Docker daemon protection](https://docs.docker.com/engine/security/protect-access/): management API and socket access are privileged.
- S08 [Docker Compose secrets](https://docs.docker.com/compose/how-tos/use-secrets/): per-service delivery of secrets, distinct from a complete at-rest encryption/backup design.
