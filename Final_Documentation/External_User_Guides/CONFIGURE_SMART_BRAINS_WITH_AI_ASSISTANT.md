# Configure Your Smart Brain With AI

Use **Build with AI** inside an existing configuration page. The assistant works
on that selected Smart Brain, private Data plugin or Engage app. It does not
create another runtime for your conversation.

Page-aware preparation is available on staging and production Console. Share
documentation and choose the page's **Prepare** command; a message is optional.
The assistant may still ask for essential missing information.

## A Typical Setup

1. Open your Smart Brain's **AI capabilities** page and choose **Build with AI**.
2. Add an OpenAPI/Swagger JSON or YAML file, documentation, a request/response
   example or a text PDF. Public HTTPS documentation URLs are available when
   the environment enables them. Imported references are never executed.
3. Review the selected documentation. Optionally choose specific API operations.
4. Choose **Prepare actions**. You do not need to write a message. Add a short
   focus hint if needed, for example: "Only order tracking and callbacks."
5. Answer any questions about missing API details or supported connection
   references. Store credentials in the normal secure connection form, not in
   the assistant.
6. The assistant saves requested changes to your editable draft. Review its
   saved diff and the actual action form, then refine the result manually.
7. Check the configuration and use the existing explicit publication/update
   workflow when ready. An assistant save is not a successful API test or a
   live deployment update.

You can configure one action or several related actions. Existing unrelated
actions, routes and unknown supported fields are retained. A READ action does
not need a knowledge collection merely because it retrieves business data.

## Other Configuration Tasks

- **Connections:** prepare supported endpoint mappings and reference existing
  secure bindings. The assistant does not call your business API.
- **My Data plugins:** translate documented HTTP JSON records into the existing
  mapping, pagination, ownership and synchronization contracts, or prepare a
  bound S3 document definition. Creating a reusable version and installing it
  remain separate actions.
- **Knowledge:** prepare source/search configuration. Discovery, approval,
  indexing and source removal remain explicit.
- **AI responses:** select the supported tone, answer breadth, length and next
  steps profiles, or prepare custom instructions.
- **Models:** prepare supported provider settings. This does not allocate
  funding, provision infrastructure or start reindexing.
- **Engage:** prepare branding, starters, tools and other supported presentation
  settings, then inspect the existing preview. An active app stays unchanged;
  the assistant offers a preview until you explicitly use its edit lifecycle.
- **Human support and specialists:** prepare supported configuration using
  installed authority. Agent assignments, review decisions and new worker code
  are outside the assistant's authority.
- **Kit setup:** get guidance and move to the relevant existing resource editor.
  A Kit guide does not silently install products or change live assignments.

## Working With Specialists

When the installed assistant has manager review enabled, **Quick edit** and
**Autonomous** use the same team. Quick edit is for a short, bounded change.
Autonomous can continue a longer task in the background. Neither mode grants
new permissions. For example:

1. From Responses, request "Make the tone Warm and keep answers Brief."
   The Responses specialist can change the tone without rewriting a length
   that is already Brief.
2. Follow up with "Make it more technical." Within the same eligible Brain
   conversation, the assistant can resume with that specialist.
3. Attach an API description and ask for a product lookup. The page is a
   hint, not a restriction. The manager can delegate the new request to the
   API specialist. Check the selected documents before sending.

The manager reviews the specialists' results and writes the final answer.
**Manager reviewed** means that review ran. It does not confirm a write,
an API connection or publication. Check the saved changes and any remaining
questions. If review is incomplete, check for an existing save before retrying.
An explanation or preview should not modify the draft.

Only eligible editing pages share this conversation. Switching Brains,
opening a separate plugin or Engage app, or using a guide-only screen does
not transfer the specialist's editing permissions.

### Configuring Your Own Team

On a compatible team workflow, **Manager review and continuity** controls
your Brain's team, not LoomAI's Build with AI assistant. **Continuity
(minutes)** sets how long a completed assignment may guide a follow-up;
zero disables reuse. **Action details** lets the team see full definitions
or load details as needed. Both choices use the same approved actions.
**Working memory** keeps selected facts available during the task. It does
not replace the saved draft or save credentials. Save the workflow draft,
review it, then publish and apply the version to change a live Brain.

## Optional Validation Corrections

**Hosted status (10 November 2026):** bounded validation feedback is deployed
and qualified on staging and production Console. Availability and the allowed
correction limit still come from the configured service.

When available, **Let AI fix validation errors** lets the assistant use the
actual configuration findings to correct its candidate within the same turn.
The initial setting comes from the service's declared default. Open **Turn
options**, then choose **Max
corrections** before sending: one or two, up to the service's allowed limit.
Two corrections means at most three attempts, including the original attempt.
Turn the toggle off for a single attempt with no automatic correction.

The controls pause while the assistant is busy. Corrections are disabled for
**Explain only** and Kit guidance. **Preview only** still does not save the draft;
allowing corrections does not grant permission to publish or change live state.
Your unsent message, document selections and correction/preview preferences stay
intact when the panel changes between desktop and mobile or is dismissed and
reopened. Changing the selected resource/task starts its own scoped inputs.
Each model attempt can consume usage. Provider, network and budget failures are
not automatically retried by this feedback policy.

While work runs, **Attempt N of M** shows the active attempt and the maximum
allowed for that turn; it does not promise that every attempt will be used.
Expand **Validation feedback** to review the turn's policy and each attempt's
status, timing, message, findings, candidate changes and runtime details. Failed
or unfinished attempts remain in that history; intermediate candidates are not
saved as separate draft versions.

The result explains why correction stopped: available checks passed, the
correction limit was reached, no further correction was proposed, a check was
unavailable, more information is needed, or a failure occurred. Cancellation
and the shared turn deadline can also stop work. An unavailable check is not a
passed check, and reaching the limit is not success. Review the retained
findings, answer any questions, continue in another explicit turn or edit
manually.

Only the final candidate may be saved through the existing editor save rules.
When enabled feedback stops to ask for essential information, its partial
proposal is retained without saving a draft change.
Those rules may permit an editable draft with remaining validation findings,
or reject a candidate that cannot be saved. **Draft saved. Needs attention.**
means there is still work to review; it does not mean the errors were fixed.
Inspect the actual validation outcome and saved diff before publishing.

## Review, Cancel And Undo

Preparation commands and normal configuration requests authorize draft saves, including replacement of
manual values in the requested scope. Manual editing pauses while AI works and
resumes from the saved result. Use **Preview only** or **Explain only** when you
do not want a draft save; these switches are under **Turn options**. Cancel suppresses late results; a provider request
already sent may still consume usage. Undo restores the selected saved draft
change, not a published release.

Failures and missing information stay visible. The assistant does not substitute
canned configuration, silently retry generation or claim tests passed.

**Saved is not the same as valid or live.** A draft may be saved with validation
findings so you can correct it in another turn or in the normal form. Review the
actual check result, not only the model's explanation. The saved diff and receipt
show what Platform really changed; the model's wording can be imperfect. A
successful configuration check does not prove that an external API is reachable.

For example, if an imported API did not document an ownership field, ask the
assistant to remove the invented mapping and keep the trusted ownership metadata.
Omitting a field from an object update preserves it; removing an existing field
requires an explicit removal. The assistant can prepare that change without
deleting and recreating the whole Data plugin.

The current bound-S3 document plugin supports TXT and JSON indexing. Uploading a
PDF or Markdown API guide into this assistant does not add those formats to your
customer's indexing pipeline. Existing storage binding, discovery, approval and
indexing controls remain the authority.

## Privacy And Limits

Your request, selected sanitized documents and scoped configuration are sent to
LoomAI's configured model provider. Share only authorized material. Known
credential fields are redacted, but this is not a guarantee that arbitrary prose
contains no confidential information. Review sources before submitting.

Sources and conversation state are encrypted in Platform's existing database
and expire after seven days of inactivity. A session supports ten documents,
2 MiB per import, 200,000 source characters and thirty turns. Select fewer
operations if a request exceeds the bounded model context. Scanned PDFs need
text extraction before upload; OCR is not provided.

At the turn limit, finish in the normal editor or delete the temporary assistant
session and start another. Deleting that session does not undo saved draft work.

The first qualified model is OpenAI GPT-5.4-mini through LoomAI's shared private
authoring service. It does not run inside every customer deployment, and this
feature does not change your deployed chat model. Other providers are not silently
substituted when this service is unavailable. Its internal usage allowance is
finite; an unavailable allowance leaves the manual editors usable.

Remove a source or delete the session to remove its temporary authoring state.
Removing a source clears the assistant conversation; legitimate saved draft
configuration and audit records remain. Explicitly reused documents are copies
in the selected session and follow that session's lifecycle.

Manual forms and Advanced JSON remain available if the assistant is unavailable.

## Page-Aware Assistance

The assistant introduces the task for the page you opened. Its preparation
command uses the selected resource, current draft, supported configuration,
selected documentation and any optional hint. You do not have to explain JSON,
route formats or validation rules. Model and search-settings pages supply
different focus even though they share a model-settings adapter.

Add documentation by file, pasted text or an enabled public URL. Related pages
offer explicit reuse of documents from the same resource; review what is
selected before starting. Adding or reusing documentation is not a model call.
Neither navigation nor opening the assistant starts paid generation or saves
the draft. The preparation command is your explicit request to configure it.

If essential information is missing, answer the assistant's question in the
message box and send it normally. Short follow-ups are supported; you do not
need to re-upload selected material or repeat the original setup instructions.
For later changes, type the outcome you want or use the page's preparation
command again. Review the actual saved changes and validation before publishing.

Kit guidance remains guide-only. Preview-only and active-app limits still
apply, and unsupported functionality is not made available by a page command.
