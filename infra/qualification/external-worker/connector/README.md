# Vega connector on macOS

Run from TheBaseRepo. Requires macOS `lsof`, JDK 21, Node 22, the demo's installed
dependencies and the candidate's local Maven cache. No install, package, release
or shared project build. Each launch copies only the two POMs and connector
`src/main` to a private `.launch-*` directory here, uses `mvn -o` and removes its
own directory on shutdown. The generated routes contain key placeholders only.

## Self-contained smoke

```sh
export JAVA_HOME=/usr/local/Cellar/openjdk@21/21.0.9/libexec/openjdk.jdk/Contents/Home
export PATH="$HOME/.nvm/versions/node/v22.23.3/bin:$PATH"
launcher=infra/qualification/external-worker/connector/launch.mjs
draft=/tmp/loomai-qualify.ExWHuarJ/vega.json
node "$launcher" --smoke "$draft"
```

This starts the real connector and Vega's pilot receiver on ephemeral IPv4
loopback ports, with a fresh in-memory SQLite session and per-run keys. It checks
the protected endpoints, tenant and scope denial, all five actions and one
upstream draft write for two identical keys. No chat, provider, remote Runtime,
existing demo database or tunnel is involved.

## Shared isolated pilot

Only for a fresh, owner-only synthetic `pilot.env` produced by the companion
`isolated/vega-config.mjs`. Use the same environment as `scripts/pilot-vega.mjs`.
The connector must run **before** starting that one-turn pilot. This command
uses the variables above and avoids inherited credentials or port overrides:

```sh
env -i HOME="$HOME" PATH="$PATH" JAVA_HOME="$JAVA_HOME" \
  node --env-file=/tmp/loomai-qualify.ExWHuarJ/pilot.env "$launcher" --serve "$draft"
```

The launcher creates no tunnel. For the generated environment the separately
managed private forward is Runtime `127.0.0.1:18099` to Mac `127.0.0.1:18099`
(`CONNECTOR_PORT`). Only the connector points to the local Vega receiver
(`VEGA_PILOT_CALLBACK_PORT=18782`). Do not expose the receiver or the pilot
client. Without port overrides the connector listens on `127.0.0.1:18082`.

- Runtime POSTs to `/actions/execute` and `/api/authz/check` with
  `X-AIFABRIC-API-KEY` (`CONNECTOR_API_KEY` = Runtime `ACTIONS_CONNECTOR_API_KEY`).
- The connector POSTs to `/api/internal/actions/execute` and
  `/api/internal/authz/check` with `X-VEGA-INTERNAL-KEY` (`VEGA_INTERNAL_KEY`).
  Both distinct keys must be ephemeral and 32-256 base64 or URL-safe characters.
- Readiness only verifies the connector's own listener and health. Vega's
  receiver exists during its pilot run. Stop the foreground launcher with
  Ctrl-C or SIGTERM; never kill an existing listener to free a port.
