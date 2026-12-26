# Plugin Authoring Design Verification

Date: 2026-11-08. Design-only evidence; no Platform implementation or deployment.

Proposal: `doc/Productization/future-work/MarketPlace/PLUGIN_DEFINITION_AND_INSTALLATION_AUTHORING_UX_PROPOSAL.md`.

The interactive second proposal is stored in the conversation's visualization
directory as `plugin-definition-and-installation.html`. The first mockup remains
unchanged and is superseded for definition/installation scope and source editing.

Run the isolated design checks with:

```sh
node verification-support/plugin-authoring-design/verify-proposal.mjs
```

The runner loads only the local fragment in headless Chromium and aborts any
network request. It imports no Platform application source and uses synthetic
objects, not private configuration. It checks source/form retention, invalid
source recovery, independent document scopes, pinned installation definitions,
Template version-only configuration, local import/export and 32 light/dark layout
cases at desktop/basic-mobile widths. Screenshots and exact results are recorded
alongside this file.

These checks are not Java manifest validation, compiler qualification, real
integration execution, authorization testing, arbitrary-precision/duplicate-key
JSON parser qualification, or a production release gate. Other type examples
exercise source retention, not validity of a complete real manifest for that type.

The preview saves only in memory; the host may remember navigation choices, but
document contents are not written to host widget state. Private draft APIs,
ownership filtering and real source/form production components remain proposed.
