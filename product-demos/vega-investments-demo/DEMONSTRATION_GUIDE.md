# Vega Investments: Forms To An AI Experience

## Open The Demo

- Demo application: https://vega.demos.loomai.pro/
- Current dedicated production Brain: **Vega Investments**, `dep-example`,
  [open configuration](https://console.loomai.pro/smart-brains/dep-example).
  It was transferred through normal configuration export/import, then rebound to
  production-owned credentials and verified. The website runs on the dedicated demo host.
  The old staging Brain `dep-example` is retained for rollback, not the active binding.
- Open a fresh demo session on the new hostname. Old cookies are not transferred
  between hosts or silently attached to another subject namespace.
- Use the existing private demo code. It is deliberately not stored in this public guide.
- A fresh browser session starts with an empty application. To repeat the demonstration, choose the reset icon and confirm **Reset this demo**. Only this session's draft, documents and conversation are reset.

This is an independent LoomAI demonstration, not a Vega integration or an investment service. All people, company records and funds are fictional. Do not upload real personal or financial information.

## Demonstrate The Python Experience

1. Open the same staging application and enter the existing private code. For a
   genuinely empty example, use the reset icon and confirm **Reset this demo**.
   This clears only your current session's form, documents and both histories.
2. Choose **Try Python AI**. This is a separate LangGraph agent, not a wrapper
   around the production Smart Brain. Opening it performs no model call.
3. Choose **Use fictional example documents** or upload the two PDFs linked later
   in this guide. Uploading prepares text; the required-field count remains 0.
4. Send: **Please complete and save my application from my uploaded records. Ask
   me for anything you still need.** No tool names, JSON or detailed instructions
   are required. The agent chooses its own reads and writes.
5. With these two PDFs, expect 29/31 required fields saved and a question about
   proposed commitment and income preference. The answer wording/order can vary.
6. Reply: **The proposed commitment is GBP 180,000.** Expect 30/31 saved. The agent
   should ask only for the income preference still missing.
7. Reply: **Please pay the income out rather than reinvesting it.** Expect 31/31,
   a saved **Distribute income** value and a clear distinction between draft
   completion and your manual declaration/review steps.
8. Choose **Back to saved forms**. Check Company, Contacts, Tax, Ownership and
   Investment, then refresh. These are the actual saved values, not copied from
   the final chat answer. Declarations remain unchecked and nothing is submitted.
9. Choose **Activate AI experience** and ask: **Can you check my saved application
   and tell me what remains before review? Do not change anything.** The original
   production Brain reads the same application, but has a separate conversation.
10. Reopen Python and ask: **Change my preferred contact method to Phone and save
    it. Keep everything else unchanged.** Return to forms, then ask the original
    Brain which contact method is saved. It should read **Phone** without writing.

The model drives tool choice, partial saves, questions and completion using
generic instructions and current tool/field contracts. It does not have a fixed
question list or a programmed document-to-form mapping. The backend still enforces
types, enumerations, ownership and unavailable operations. Asking AI to confirm
declarations or submit an investment cannot make those capabilities available.

**Stop versus close:** closing only dismisses the window; a working indicator
remains on its entry button. Stop requests cooperative cancellation for that
specific run, without undoing already executed saves. The helper is not promised
to resume after a service restart. Inspect saved progress before retrying.

**Limits:** the Python service has a generous per-request model-call/deadline
ceiling and a persistent demonstration spending guard. A new user message can
continue the same conversation; it is not limited to 40 customer messages. More
retries are not a substitute for fixing repeated tool/contract problems.

The new [full HD widescreen walkthrough](https://tcp-wants-demo-conversation.trycloudflare.com/player.html?video=python-wide)
is 2 minutes 44 seconds at 1920x1080. It shows empty forms, actual PDF uploads,
three live Python turns, every saved section, manual-only declarations and a
refresh with the independent conversation retained. Mouse highlights and 11
chapter captions are included at original speed, without voiceover. Captions
occupy a separate strip below the captured application, never covering controls.
Phone/desktop playback, chapter seeking and MP4 byte ranges passed. Local file:
`verification/phone-v2/Vega-Investments-Python-AI-widescreen-1080p.mp4`.

The earlier 53-second [Python phone recording](https://tcp-wants-demo-conversation.trycloudflare.com/player.html?video=python)
shows the real three-turn 29->30->31 journey, then saved forms and refresh. It has
mouse highlights, chapter navigation and no voiceover. Earlier staging films are
retained separately. The unlisted player is not authenticated; the Mac/server/
tunnel must remain online. Code is in the separate private
[Python repository](https://github.com/mahmoudashraf/vega-investments-python-agent).

## Earlier Staging Recordings

These films predate the production transfer and Python window. They show the
same form/document journey, but are not evidence for the current production binding.

- [The actual Smart Brain configuration](https://tcp-wants-demo-conversation.trycloudflare.com/player.html?video=brain): 2:28, landscape. Shows **Vega Investments**, verified staging v10, GPT-5.4, autonomous execution settings, generic workflow instructions, `vega_*` READ/WRITE actions and stored prompts. No configuration is edited in the tour.
- [The fully renamed customer journey](https://tcp-wants-demo-conversation.trycloudflare.com/player.html?video=journey): 3:16, portrait. Empty forms, uploaded PDFs, the model's question, amount-only reply, remaining answer, saved forms and refresh. All three real-model goals passed: 29/31 -> 30/31 -> 31/31. Declarations remain manual.

These are original-speed recordings with chapter captions and mouse highlights,
not voiceovers. Both clips passed phone-sized/desktop browser playback, seeking,
tab switching and HTTP206 range checks. The player supports MP4 download and
retains earlier recordings in a clearly labelled archive. Its URL is temporary, unlisted and not
authenticated; keep the Mac awake/online and the gallery/tunnel running.
Restarting the tunnel may change the URL.

To inspect the actual Console yourself, sign in normally and open the existing
Brain under staging, not a new copy:

- [Conversation flow and autonomy instructions](https://loomai-platform-ui.46.224.145.148.sslip.io/smart-brains/dep-example/responses/execution?targetProfileId=dtp-coolify-staging-behavior)
- [Action definitions and parameters](https://loomai-platform-ui.46.224.145.148.sslip.io/smart-brains/dep-example/capabilities/actions?targetProfileId=dtp-coolify-staging-behavior)
- [Managed prompt instructions](https://loomai-platform-ui.46.224.145.148.sslip.io/smart-brains/dep-example/responses/instructions?targetProfileId=dtp-coolify-staging-behavior)

Autonomous mode uses the workflow instructions, authorized action contracts and
observations, plus published system/answer guidance. It does not separately run
the standard-mode intent/action/clarification stages. The tour labels those
stored standard-mode prompts accordingly. Managed behaviour profiles also
compile generic tone, evidence and next-step guidance into the published prompt
artifact; editable source text and compiled runtime text need not be identical.
No missing-field checklist or sample-answer instruction is added by that process.

Current journey screenshots were refreshed from the verified Vega app. Earlier
adaptive-workspace examples and qualification records remain historical and have
not been silently relabelled.

## Earlier ALDER Phone Recording

[Watch the earlier missing-information journey](https://tcp-wants-demo-conversation.trycloudflare.com/archive/partial-answers.mp4).
The new portrait recording is 3 minutes 5 seconds. It shows an empty application,
actual PDF uploads, the AI's missing-information question, an amount-only reply
saved to 30/31 fields, the final income answer saved to 31/31, every original form
section and a refresh retaining the saved values and conversation. Declarations
stay unchecked. All three real-model turns passed; no response was scripted or
replaced and the model waits remain at their original speed.

The player has chapter links, native phone playback, an MP4 download and access
to the earlier recording. Captions and mouse highlights are included; there is
no voiceover. Phone-sized and desktop browser playback, seeking and HTTP206 byte
ranges passed. The URL is unlisted, not authenticated; the Mac must remain awake
and online with the gallery/tunnel running. A restarted tunnel may change it.

Local file: `verification/phone-v2/archive/partial-answers.mp4` (historical recording).
Reproduction uses `scripts/record-partial-answers-staging.mjs`, followed by
`scripts/export-partial-answers-video.mjs`; private admission material is never
included in the recording or shared gallery. Exact receipts are in
`VERIFICATION.md`.

## The Story To Demonstrate

An investor has an existing corporate application with many inputs. They switch to an AI experience, provide company records, answer the genuinely missing questions, and return to the same completed forms. The AI saves real draft data through the application's authorised APIs. It does not merely produce text to copy into a form.

![The empty six-tab investor application](guide-assets/empty-forms.png)

## Walkthrough

1. Start in **Application forms**. Show the Company, Contacts, Tax & classification, Ownership and Investment tabs, followed by Review. There are 32 editable fields, 31 required. The initial saved-field count is zero. Placeholder examples are not saved values.
2. Choose **Activate AI experience**. This changes the interface; it does not run the model or prefill any fields.
3. Choose **Add sample documents**, or upload the two PDFs manually. They are ordinary files processed by the same upload and text-extraction API as other documents:
   - [Company record](https://vega.demos.loomai.pro/examples/northfield-company-record.pdf)
   - [Tax, ownership and draft preferences](https://vega.demos.loomai.pro/examples/northfield-tax-ownership.pdf)
4. Show the document filenames and readable-text status. The saved-field counter has not changed. Receipt and text extraction are not compliance verification.
5. Choose **Complete my application from these documents**, or type: `Use my documents to complete and save our application. Ask me only for what is missing.`
6. Allow the configured Brain to work. It can read the saved application and field schema, read the uploaded text, save requested partial draft updates, and check the result. The saved summary/activity comes from backend state, not simulated animation.
7. The sample records intentionally omit two decisions: proposed commitment and income preference. The expected first result is 29 of 31 required fields saved, with a short question about those two decisions. Wording can vary. If the counter has not changed, a prose claim is not proof of a save.
8. Answer naturally: `Use GBP 250,000 and reinvest the income.` The same conversation continues the goal. The expected final draft is 31 of 31 required fields saved; declarations remain unconfirmed.
9. Choose **Return to forms** or **View saved forms**. Inspect every tab. Company identity, contact, tax, ownership, signatory and draft investment values are now saved in the actual inputs. AI-written fields are labelled for review.
10. Change a contact value yourself and choose **Save section** (or **Save & continue** on a narrow screen). Refresh the browser and confirm the saved values remain. Returning to AI retains the conversation; navigation does not start another model call.
11. Open Review. Read the attached documents and personally tick the demonstration declaration. The AI has no declaration or submission tool.
12. Choose **Request demo review**, inspect the confirmation and confirm. This records a demo receipt only. It sends no email, approves no compliance, signs nothing and moves no money.

## Questions Follow The Available Information

The sample's two unanswered investment choices are not a prompt checklist.
Required inputs and allowed choices come from the live application/tool schema.
The assistant uses the requested goal, saved draft, authorized documents and
conversation to decide which capabilities to call and what it genuinely needs
to ask. A field missing from the form may already be available in a document.

Answering only part of a question is supported: known answers should be saved,
unanswered values left unset and only the remainder requested. There is no fixed
tool order or requirement to provide every missing value before useful draft
progress can be saved. New business fields belong in the capability/schema
contract, not individual missing-field instructions in a prompt.

For a variation, upload a fictional record that supplies the investment choices
but omits contact, tax or signatory details. Check the actual saved values after
each reply; a statement that information was saved is not sufficient proof.
Declarations, compliance and financial actions retain their separate boundaries.

### Observed Generic Questions And Partial Answers

The current staging configuration passed eight real UI goals across three fresh
sessions using GPT-5.4 and Framework0.8.74. Only this demo Brain's model changed;
the comparison kept the same generic prompts, actions, token limit and security.
The mini model sometimes prematurely requested existing records, so the earlier
recording alone is not proof of this broader generic-question qualification.

In one varied fictional record, investment choices were present but telephone,
tax reference and a different signatory's email were absent. The AI saved 28/31
fields and identified those actual gaps without a field-specific prompt:

![Actual generic missing-information result](guide-assets/generic-missing-details.png)

The applicant replied only `My contact telephone is +44 20 0000 9632.` The AI
saved it, preserved the other values and requested only the two remaining items:

![Actual partial answer saved, with only the remaining details requested](guide-assets/generic-partial-answer.png)

Replying with the tax reference and signatory email completed 31/31 fields.
The two original PDFs also passed with split answers: `The proposed commitment
is GBP 180,000.` saved 30/31; `Please pay the income out rather than reinvesting
it.` then completed the draft. Neither journey authorised declarations,
compliance approval or financial execution. See `VERIFICATION.md` for the
retained failures, fresh repeat and 21-case security result.

![Real autonomous preparation and the applicant's missing decisions](guide-assets/ai-preparation.png)

![The same original forms, now populated with saved application data](guide-assets/saved-forms.png)

## Verified Walkthrough

The SDK0.8.74 staging release passed normal apply and verification. Six real-model
goals across three fresh users passed the document extraction/save/follow-up
journey, including different commitment and income choices. Two repeated live
21-case security matrices rejected cross-user conversations and application
reads/writes without changing the other user's data. These are observed results,
not a promise of perfect behavior for arbitrary documents.

The historical replacement recording is `verification/phone-v2/archive/forms-to-ai.mp4`,
approximately 1 minute 54 seconds, with mouse highlights and chapter captions.
It includes the actual model calls, all form sections, a persisted manual edit
and the separate manual final check. It has no narration; the shared phone URL
is temporary, not permanent hosting. See `VERIFICATION.md` for exact receipts.

[Watch the replacement walkthrough](https://drop-buffalo-club-indexes.trycloudflare.com/player.html).
This temporary link is unlisted, not authenticated. It works while the host Mac
remains awake/online and the gallery/tunnel run; restarting the tunnel changes it.
Only fictional demo data is included. Phone and desktop playback/seek were tested.
The recording precedes the generic-prompt/model comparison above; it has not
been relabelled as a recording of those newer tests.

## What Actually Runs

- One configured, published staging Smart Brain using the canonical conversation endpoint and Framework conversational autonomy. There is no direct model-provider loop hidden in this app.
- Four READ capabilities: application/schema, uploaded document text, approved fictional guidance and saved-state validation.
- One WRITE capability: a partial update to the applicant's allowed draft fields, with atomic persistence and idempotent receipts.
- Both interfaces use the same session-owned application record. The application server persists fields, uploads, conversation references and receipts in SQLite; the Brain uses its existing managed AI-state store. No new paid storage or server capacity is needed.
- Uploaded documents are read through the authorised document tool, not indexed RAG. Do not describe this demonstration as an indexing or reranking proof.
- The Brain may save justified values without confirmation at every step once the user requests preparation. Missing facts are questions, not invented defaults. Final declarations and review are separate manual controls.

## Boundaries And Limits

- Opaque browser sessions expire after eight hours; this is a demonstration, not a durable investment account.
- Text PDFs, UTF-8 TXT and Markdown are supported: 5 MB per file, 20 PDF pages, 30,000 extracted characters per file, 60,000 combined characters and ten files per session. Scanned/encrypted/unreadable PDFs show a preparation error instead of invented extraction. No OCR is claimed.
- One PDF preparation runs at a time. Live AI requests are bounded; opening, restoring, uploading and polling never invoke inference.
- **Stop waiting** stops the HTTP wait, not a promise to roll back a completed save. Refresh the saved draft before retrying.
- Customer, tenant, deployment, issuer, end-user session, expiry and scopes are checked by the receiver. Another session cannot fetch these documents or select this application through model parameters.
- See `VERIFICATION.md` for actual test and release evidence. Source code, controlled transport tests and this script are not proof of live model quality.

## Autonomy And Recovery

The LLM chooses the next authorised READ or draft WRITE, sees its real result,
then decides again. The application does not impose an onboarding tool sequence
or interpret the customer's words with keyword matching. The framework supplies
the current goal, approved history, tool contracts, actual observations and
structured validation feedback.

Malformed decisions are returned to the model for correction within the published
limits. The applied configuration allows six corrections per segment, eight
consecutive no-progress decisions and a 120-second active-turn deadline. Native
JSON output assists providers that support it; it does not decide business facts
or grant permissions. These are finite recovery ceilings, not guaranteed success.

A failed explanation after a save does not undo the saved data or authorise
replaying the write. Inspect the actual saved-field counter and activity before
retrying. Genuine missing business decisions remain questions for the applicant.
Ownership, required executable inputs, consent, expiry and budget checks remain
hard boundaries regardless of how many repair attempts are available.

## Standard Brain Authentication

The browser holds only an opaque HttpOnly demo session. The application backend
creates a short-lived signed `RPA1` END_USER assertion using the Brain target's
frozen private authority. It calls the normal canonical conversation endpoint,
not an administrator or provider API. Runtime ingress checks signature, expiry,
issuer, audience and configured customer/tenant/Brain ownership. Conversation
ownership is checked before a foreign message could reach the model.

The connector preserves the verified context. The business API independently
checks the actual session, application ownership and READ/draft-WRITE scope,
then commits an allowed update and its receipt atomically. Knowing another
application or conversation ID grants no access.

The access-code admission is intentionally synthetic, not production SSO. A real
integration replaces admission with the application's authenticated user and
issues the same standard scoped Brain context. Backend signing material and
provider credentials never belong in the browser.
