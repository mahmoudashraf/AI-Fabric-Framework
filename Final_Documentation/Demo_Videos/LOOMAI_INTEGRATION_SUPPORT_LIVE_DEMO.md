# LoomAI Integration Support: Live Customer Journey

[Play the video](LOOMAI_INTEGRATION_SUPPORT_LIVE_DEMO.mp4)

Recorded on 31 October 2026 at `https://console.loomai.pro`, using an existing
test customer and the live production support deployment. Duration: 2:31.
Format: H.264, 1680 x 1120, 25 fps, with captions and pointer highlights; no audio.

## Chapters

- 00:01: Open Integration support.
- 00:07: Describe the integration request and choose Engage.
- 00:28: Leave resource diagnostics permission off.
- 00:32: Submit the request and wait for its real AI response.
- 00:44: Read guidance for website embedding and a standalone workspace.
- 01:10: Open the retrieved support-document panel.
- 01:20: Ask a follow-up about dealership policies in customer-owned S3 storage.
- 01:43: Read the indexing and policy-update verification checklist.
- 02:08: See that human support remains available.
- 02:13: Resolve the request explicitly.
- 02:25: Return to the saved request list.

## What Was Verified

Request `SUP-example-512` was created through the actual customer form.
Its intake became the initial user message. The follow-up used the same
conversation. Both AI calls returned successful responses, with five and ten
retrieved sources respectively. Responses were not mocked, rewritten, replayed
from rehearsal, or replaced by editorial captions. Waiting time was retained.

The setup answer gives actionable guidance: use the installation snippet from
Console, keep private credentials out of website code, use the public
installation identifier, connect the verified deployment, configure branding
and origins, and test the real workspace. It correctly permits embedded and
standalone delivery to share a deployment.

The policy answer distinguishes source files from derived evidence. It explains
read-only storage access, approved audience, discovery, registration, preview,
indexing, reconciliation and verification. It correctly says that refreshing a
revision alone does not make a changed policy serve, and recommends inspecting
source/version/chunk evidence and testing the actual app.

These points were reviewed against the approved Engage and Document Knowledge
support guides. The video file decoded without errors; representative frames
were inspected for readability and exposed credentials. A subsequent read-only
reload confirmed RESOLVED status, two user messages and two AI replies, with no
new AI requests. The recording session was signed out. Rehearsal requests were
also resolved without granting diagnostics permission.

## Scope And Limitations

This is documented setup guidance, not proof that a customer's website was
installed or that its policy files were indexed during the video. No deployment,
runtime, framework, prompt, storage connection or account assignment was changed.
Only the demonstration support cases and their conversations were created.
Human handover is visible as an option but is not exercised in this recording.

The first answer has an awkward opening sentence about the website script; its
subsequent checklist is useful and grounded. A separate broad rehearsal question
about diagnostics and escalation returned a generic answer. That question is
not in this fresh two-turn recording, and its weak result must not be counted
as a success or concealed by a claim that all support queries pass.

One earlier recording attempt stopped because the recorder looked for a source
button not used by this view. Only the recording automation was corrected to
open the existing Show Panel control. The product was not modified.

## Reproduction

Use an existing, normally signed-in customer test account. Keep its Playwright
storage state outside Git; it contains authentication material. Running the
recorder creates a fresh support request and incurs real AI usage.

From the repository root:

```bash
RECORDING_STORAGE_STATE=/absolute/private/customer.storage-state.json \
node Platfrom/loomai-site/scripts/record-loomai-integration-support-live-demo.mjs
```

The recorder writes the MP4, a source WebM, chapter timings, actual answer text,
retrieved-document evidence and screenshots beside this file. The original
authentication material and rehearsal evidence remain private. Do not add the
large video files or private browser sessions to Git just to share them.
