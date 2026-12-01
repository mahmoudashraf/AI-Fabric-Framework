# ALDER: From Forms To An AI Investor Experience

## Purpose

Demonstrate how an existing portal can become a goal-led AI experience without
removing its forms, business APIs or user permissions. ALDER is an independent
LoomAI demonstration, not a Vega product or an investment service. All company,
investor, fund and guide data is fictional. Use synthetic uploads only.

The AI uses a separately configured staging Smart Brain and its autonomous
conversation workflow. It can read approved sources, prepare a draft, update
requested contact details and choose a registered workspace. It does not invent
screens, execute browser code, approve compliance or submit investments.

## Watch The Recorded Run

[Play the real staging walkthrough](http://127.0.0.1:8767/player.html).
The local player needs this Mac to remain awake. It is not a public phone link.
The MP4 is `verification/video-attempt-2/ALDER-live-walkthrough.mp4`, 2 minutes
21 seconds, H.264, 1600x1000. It has mouse highlights and chapter captions, not a
voiceover. Login credentials were excluded from the exported recording.

Chapter cues: 00:00 introduction; 00:06 preparation; 00:39 contact update;
00:53 comparison; 01:22 upload and investor confirmation; 01:52 original views.
The three AI requests ran at normal speed, approximately 13.0, 3.7 and 6.7 seconds.
This is one successful observed run, not a guarantee of identical model output.

## Before The Meeting

1. Open the [staging demo](https://alder-investor-demo.46.224.145.148.sslip.io).
2. Enter your private demo access code before sharing your screen. The code is
   kept outside Git in the task's private credential handoff; never include it
   in a recording, slides or a public URL.
3. Use a desktop browser at 1440 pixels or wider, 100% zoom. Close unrelated tabs
   and notifications. Mobile is supported, but desktop best shows the adaptation.
4. Choose **Reset my demo**, then confirm **Reset my application**. This resets
   only this browser's synthetic application, uploads and local chat display.
5. Check the application starts with **4 of 6 sections prepared**, contact
   `Alex Morgan / alex@example.test`, and **Request review** disabled.
6. Prepare `examples/current-registry.txt`, included beside this guide. It is a
   fictional document, not a real company extract.
7. Have the recording available as a fallback. Do not repeatedly resend a prompt
   while the Brain is working: one goal can involve several reads and writes.

Operator note: the app and Brain runtime are live, but the normal Platform apply
has an open Coolify GET-versus-POST start compatibility issue. Its two failed
release records remain visible. ALDER's own services were started through the
supported native API and independently verified. Do not present the Console's
release status as green. See [verification notes](VERIFICATION.md).

## Opening: 30 Seconds

Say: "A traditional investor portal asks the customer to navigate pages and
complete forms. Here, the customer states the outcome. A configured Smart Brain
uses the existing business APIs, saves only permitted changes, and brings the
right working view to the customer. The original controls are still available."

Show the navigation, six-section readiness and the command dock. Mention that
four sections already come from saved company records. This is not an empty-form
or document-extraction claim.

## Act 1: Prepare An Application

Click **Prepare my application**, or enter:

> Use our existing company records to prepare the application draft. Show only what is missing in the application workspace.

Wait for the request to finish. Expect a saved preparation event and an
application view identifying the current registry extract and declaration as
the two remaining items. The AI should not ask for company information already
available through its profile READ action.

Click **Review saved activity** to show the actual draft-save event, then close
the panel. Say: "This is a real application write through an authorized tool,
not just generated advice or a pretend checklist."

![Real staging application after AI preparation](guide-assets/application.png)

## Act 2: Make A Requested Change And Check It

Enter:

> Change the operations contact email to team@example.test, then check what is still missing.

Expect `team@example.test` in the saved application and an activity entry for the
AI contact update. Other fields should remain intact. Remaining items should
still be the extract and declaration, not a new request to re-enter the profile.

Reload the page and enter the access code again if asked. The saved contact and
conversation should still be present in the same browser session. Use the
conversation-turns control to show the prior request and answer.

Say: "The Brain can carry out several permitted steps for one goal. The business
backend still decides which application belongs to this visitor."

## Act 3: Let The UI Follow The Question

Enter:

> Compare the onboarding and liquidity terms of the two funds using the approved guides, and open the comparison workspace.

Expect the comparison workspace, two fictional funds, and inspectable approved
guide excerpts. Open **Open original guide**, read the relevant section, then
close it. The comparison must not be presented as a personalized recommendation,
guaranteed return or suitability decision.

Say: "The question changed the working surface. The Brain selected a supported
comparison component through a successful tool result. It did not generate
arbitrary HTML or replace the application's security rules."

![Real AI-selected sourced comparison](guide-assets/comparison.png)

Optional extra AI prompt, only if time and the test allowance permit:

> Show the application as a goal canvas, focused on what I need to do next.

You can always use **Canvas** in the navigation without spending another model
call. Do not describe a manually selected view as an AI-selected result.

## Act 4: Keep Important Decisions With The Investor

1. Return to **Application** using the navigation.
2. Upload `examples/current-registry.txt` through **Upload current extract**.
   Expect a received-for-review state. Received does not mean verified.
3. Open **Read the declaration guidance**, then close it.
4. Select **I confirm the declarations are accurate** yourself.
5. When all six sections are prepared, click **Request review**.
6. Read the confirmation, then choose **Confirm review request**.
7. Show **Review requested** and the recorded review receipt in saved activity.

Say: "The AI helps prepare the work. The investor still supplies the document
and confirms declarations. This receipt is a review request in the demo, not
compliance approval, an adviser assignment, an email or an investment order."

![Actual review-request receipt state after explicit user confirmation](guide-assets/review.png)

## Act 5: Show That Forms And Sources Remain Available

- Choose **Full form** to show the original editable contact controls.
- Open **Documents** to inspect the three approved synthetic guides and the
  uploaded extract. Uploads are inert downloads, not automatically indexed RAG.
- Open **Canvas** to show the same saved progress as connected steps.
- The investor-services help control records a local demo request only. It does
  not contact a real adviser, connect Desk, send email or schedule an appointment.

Close with: "LoomAI supplies the configurable intelligence layer. The company
keeps its portal, APIs, ownership checks and final business controls."

## What Powers The Demo

The [ALDER Smart Brain](https://loomai-platform-ui.46.224.145.148.sslip.io/smart-brains/dep-9258e18b)
has seven capabilities: profile, approved guidance, workspace selection, fund
comparison, readiness validation, draft preparation and contact updates.
Five are READ operations; two are requested draft WRITE operations. There is no
separate specialist team in this configuration.

Flow: browser session -> ALDER backend -> signed, scoped canonical Brain
conversation -> Framework autonomy -> REST Connector -> ALDER business receiver
-> real state/receipt -> registered UI view and model answer.

The browser never receives provider keys, connector keys or assertion-signing
secrets. Application ownership comes from the verified session, not from an ID
supplied by the user or model.

## Recovery And Presenter Notes

- **Slow answer:** leave it working. The configured goal deadline is two minutes;
  avoid promising instant completion. A single request can require multiple calls.
- **Error after a save:** refresh and inspect saved state/activity before retrying.
  A failed narration is not proof that a write failed.
- **Stop waiting:** cancels the backend wait, not necessarily already admitted
  runtime work. Inspect actual state before retrying or resetting.
- **Unexpected answer:** use the source viewer or original form. Say what happened;
  do not claim the AI completed a step unless the saved state confirms it.
- **Another browser looks empty:** expected. Each browser gets an isolated
  synthetic application. Use the same browser for the full demonstration.
- **Staging unavailable:** use the recording. Local preview works manually but
  is disconnected unless its own legitimate runtime credentials are configured.
- **Reset afterwards:** reset only your demo, never delete shared Platform data.

## Do Not Claim

No real KYC/AML verification, real fund data, OCR, suitability assessment,
investment advice, signature, subscription, money movement, production rollout,
live human service or universal AI reliability is demonstrated here. Indexed
RAG, S3 uploads and multiagent specialists are not part of this small demo.

Hosted verification outcomes and known setup limits are recorded separately in
[VERIFICATION.md](VERIFICATION.md). Consult that file before a live presentation.
