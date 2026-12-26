# Owned Lab TLS Probes

This helper performs GET-only checks through the existing owned server. It never
applies/releases a Brain, changes configuration, restarts services or enables the
assistant. Finish active installer commands first. Main owns execution.

```sh
node infra/self-hosted/lab/probe-tls.mjs --state $HOME/.codex/private/loomai-self-hosted-01079
```

The default checks native API, Console and Engage apex HTTPS. Curl executes in the
owned outer server with its installation CA and `--resolve` to fixed loopback
443. The original URL hostname remains the TLS SNI/verification name. No insecure
flags, redirects, external proxy or laptop DNS rewrite are used. Results must
include successful certificate verification, the fixed remote IP and expected
service bodies. An installer lock blocks probing during configuration changes.

To include an actual runtime/app, supply a private mode-0600 JSON input file with
only these fields, populated from the real release/app workflow:

```json
{
  "runtimeUrl": "https://ACTUAL_RUNTIME_HOST.UNDER_NATIVE_SUFFIX",
  "appOrigin": "https://ACTUAL_APP_SLUG.apps.NATIVE_SUFFIX",
  "installationId": "ACTUAL_PUBLIC_INSTALLATION_ID"
}
```

```sh
node infra/self-hosted/lab/probe-tls.mjs --state /absolute/private/lab --input /absolute/private/actual-tls-input.json
```

Do not substitute an HTTPS URL for an existing HTTP release: use its actual
current advertised URL, or leave runtime input absent until the normal workflow
produces HTTPS. App origin and `awi_pub_` identity must be supplied together.
The wildcard app health/config routes must reach Engage and its exact HTTPS API.
Bootstrap uses the browser's real Origin-only lookup endpoint, no installation
query workaround. It requires the exact installation ID, standalone app URL,
exact CORS origin and same-installation HTTPS installer assets. A random unknown
app origin must return 404 without CORS admission. Backend readiness remains in
force: labels or certificate health alone do not manufacture `APP_DELIVERY`.

The private result is host-state `tls-probe.private.json`. Without actual app
inputs, its result is `CORE_TLS_ONLY`, not an app-delivery pass. Successful app
bootstrap is only `APP_BOOTSTRAP_TLS_OBSERVED`, not a conversation/retrieval proof.
Failures overwrite the result with `FAILED` and completed checks only. These
checks qualify the native private TLS route, not public DNS, the API JVM's loaded
truststore, browser SPKI transport, app login, chat or production TLS issuance.

Assistant enablement stays with agent6's separate verified-binding helper under
`verification-support/self-hosted-platform`; this probe does not mutate its files
or flags. Canonical inner environment is `/var/lib/loomai-install/state/backend.env`.
