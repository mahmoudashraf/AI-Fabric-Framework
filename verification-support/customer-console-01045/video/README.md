# Customer Console Live UI Recording

Recorded 24 October 2026. Silent, captioned MP4 with click highlights, 1600x1080,
25 fps, 7 minutes 2 seconds. The video lives locally under
`Final_Documentation/Demo_Videos/finals/LOOMAI_CUSTOMER_CONSOLE_FROM_SETUP_TO_LIVE_WORKSPACE.mp4`.
Its adjacent `.chapters.json` contains the timestamped captions.

## What Is Actually Recorded

- 00:00: new reviewed-offer dealership configuration, including optional AI-state
  storage and an actual placement probe. Creation is configuration-only.
- 00:46: new assignment and a real Engage app draft.
- 01:46: explicit transition to the EXISTING verified live canary. This recording
  does not provision the new draft, publish it, run a new deployment, or execute
  another promotion. Earlier fresh staging-to-production evidence remains in the
  010.45 execution record.
- 02:01: existing staging release, active policy sources, external inventory
  integration, human support and production promotion views.
- 02:45: previous production verification and current go-live status. Expired
  time-limited readiness/admission evidence is visible and called out, not renewed
  or presented as a new successful approval.
- 03:24: real public production workspace, live inventory cards, selected vehicle
  context and answers citing registered dealership policies.
- 04:49: real Supabase sign-in with credentials masked; separate authenticated
  conversation, with no automatic replay.
- 05:20: explicit human handover, actual customer message, Basic Inbox operator
  claim and reply, authorized return to AI, and another cited policy answer in
  the same signed-in conversation.

The only returned action is the read-only `dealership_search_inventory` action.
No test-drive, callback, lead, confirmation or booking command was dispatched.
All recorded browser phases passed with zero page errors or blocked commands.
The MP4 decoded successfully; overview, sign-in and handover frames were visually
reviewed. Captions are outside the application viewport and do not cover controls.

## Safety And Cleanup

Console sign-in happens before recording starts. Shopper email/password and the
operator key are masked in the recorded page. Raw recordings, credentials,
responses, scopes and command receipts stay in the private run directory; do not
publish that directory or add it to Git.

Recording-only configuration `dep-example` had zero releases and provisioned no
runtime, database or vector service. Its unused app draft
`awi_pub_13230f580dd35845d70ff46e7fb152d8` was deleted and the empty deployment
configuration was archived. Its never-activated assignment remains attached to
the archived configuration: normal deletion/unbinding returned explicit 409
lifecycle restrictions, and no protection was overridden. Failed cleanup receipts
are retained privately. Existing live app, release, assignment revision, URL and
row version were unchanged. The recorded handover was returned to AI.

## Reproducing A Recording

`record-customer-console.mjs` uses the installed Playwright dependency from
`Platfrom/ui`. Supply private `--root`, `--credentials` and `--scope` paths.
The scope is the same actual production-scope contract as the existing hosted
workspace verification runner. Run `setup`, then `app` with the newly returned
deployment ID, then `operations`, then `workspace`. New setup/app modes require
`--fresh-name` and/or `--fresh-slug`; workspace also requires `--shopper` and
`--operator-key` private files. Record against live routes only.

Do not replay consumed setup/app/cleanup intents. Inspect the original effect
receipt and actual resource state first. Cleanup is not a recorded user-flow
step; never point it at the live canary. Reviewed-offer assignment retirement
restrictions must not be bypassed for video cleanup.

Render the four accepted captures with:

```sh
node verification-support/customer-console-01045/video/render-customer-console-video.mjs \
  --root /absolute/private/new-recording-directory \
  --output /absolute/path/to/new-video.mp4
```

Rendering adds captions and joins the real clips without changing API responses
or application state. Existing output files are preserved. Never add the large
MP4 or private inputs to Git merely to share the result.
