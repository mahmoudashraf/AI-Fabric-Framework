# Medium Workflow Illustrations

Six diagrams accompany the two Medium articles, exactly three per article.
LinkedIn drafts are unchanged. Each diagram has an editable SVG source and a
2880-pixel-wide PNG export for Medium. All text is deterministic and reviewed
against the articles and current conversation-control contracts; these are
code-authored diagrams, not image-model generations or screenshots of new UI.

## AI Fabric Article

1. [Application/framework boundaries](ai-fabric-01-application-and-framework-boundaries.png): after the framework-only introduction.
2. [Handover authority lifecycle](ai-fabric-02-handover-authority-lifecycle.png): after the authority lifecycle explanation.
3. [Admission and stale AI lease](ai-fabric-03-governed-admission-and-ai-lease.png): after the stale-turn section.

Required email/consent is the demo's application policy, not a mandatory
framework rule. The model selects a registered action; trusted application
validation and framework commands control the state transition. No LoomAI
control plane or hosted inbox is required by the framework-only demo.

## Dealership Article

1. [Control-plane/deployment architecture](dealership-01-platform-and-deployment-architecture.png): after the dedicated-deployment explanation.
2. [Stock/document indexing freshness](dealership-02-stock-sync-and-index-freshness.png): after the stock synchronization section.
3. [Buyer-to-staff workflow](dealership-03-buyer-to-staff-workflow.png): after the human-assistance section.

All dealership illustrations describe the synthetic Northfield demo. They do
not prove real Auto Trader access, rights, endorsement, certification or deal
creation. Customer/provider credentials never enter the browser. Baseline stock
sync and signed notifications are parallel inputs, not a mandatory sequence.
The displayed buyer journey is illustrative, not keyword-based routing or a
hardcoded sequence imposed on the conversation.

## Publication And Reproduction

The articles already contain image positions, descriptive alt text and captions.
Upload the PNGs at those positions in Medium; relative repository image links
are for local previews and are not automatically public image hosting. SVGs
are retained for edits, not required as Medium uploads. This task does not
publish either article or modify the public website.

From the repository root, reproduce exports and layout checks with:

```bash
node Final_Documentation/External_User_Guides/Publishing/assets/medium-workflows/render-workflows.mjs
```

The renderer reuses the standalone workspace's installed Playwright dependency,
checks SVG parsing, text containment and text overlap, and writes the PNGs and
`render-gate.json`. The final outputs were also inspected visually. It does not
call AI providers, live deployments or an image-generation API.
