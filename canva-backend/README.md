# CardLAB Canva gateway
The gateway runs on Cloudflare Workers with D1 or on standalone Node with SQLite. See the [Cloudflare setup and acceptance guide](CLOUDFLARE.md). Both runtimes share the Android API.

Design, template and account management requests require a short-lived CardLAB bearer session. The server must validate the session, associate it with a single Canva account, and enforce ownership of every design, job, and download ID. Never accept arbitrary upstream URLs from clients.

POST /designs {title,width,height} -> {id,editUrl}
GET /designs/:id/editor -> {editUrl}
GET /templates?query=&continuation= -> {items:[{id,title}],continuation}
GET /templates/fields?id=... -> {coverField}
POST /autofills {templateId,title,playlistTitle,width,height,cover?} -> {jobId}
GET /autofills/:jobId -> {status,design?,reason?}
POST /designs/:id/exports {format:"png"} -> {jobId}
GET /exports/:jobId -> {status,downloadId?}
GET /downloads/:downloadId -> image/png (max 25 MiB)

OAuth: server-generated state and PKCE verifier, single-use state with expiration, HTTPS callback, server-side token exchange, encrypted token storage. Mobile login requires a separate one-time exchange bound to the initiating app session. No client secret in mobile app. No unauthenticated Canva proxy.

Implementation must use durable ownership and session storage, atomic refresh-token rotation, request timeouts, rate limiting, and safe upstream export URL retrieval. Operators provision CardLAB sessions on the gateway host.

## Standalone Node service
Use Node 22 or later. From the repository root, run `npm ci --prefix canva-backend` to install dependencies and `npm test --prefix canva-backend` to run the gateway suite.
Start with `node canva-backend/start.mjs` after setting environment variables:
- CANVA_CLIENT_ID and CANVA_CLIENT_SECRET: registered integration credentials.
- CANVA_REDIRECT_URI: registered HTTPS URL ending exactly in /oauth/callback.
- CARDLAB_VAULT_KEY: persistent random 32-byte key encoded as 64 hex characters.
- CARDLAB_DATABASE: absolute path to a private persistent SQLite database.
- CANVA_EXPORT_HOSTS: comma-separated exact, independently verified Canva export hostnames.
- PORT: optional loopback port (default 8787).
- CANVA_RETURN_NAVIGATION: set to `true` after registering the HTTPS Canva Return URL. See the [Studio handover](../STUDIO-PHASES-2-3.md).
- CANVA_BRAND_TEMPLATES: set to `true` after enabling the two Brand Template scopes in the Canva Developer Portal. The default preserves the existing scope request. Reconnect Canva after enabling the flag. See the [Phase 1 handover](../CANVA-INTEGRATION.md).

Never commit these values. Restrict database and key access; preserve the key across restarts.
The server binds only to 127.0.0.1. A TLS reverse proxy is required for remote access. Allow up to 720,000 bytes on `POST /autofills` for the optional Base64 JPEG. Keep request bodies and OAuth credentials out of proxy logs.
Do not log authorization headers, callback query strings or export URLs.
The service limits global request rate and concurrent handlers; configure per-client limits at the proxy.
Run a single service process; distributed token rotation and coordination are not implemented.
Session issuance is deliberately not exposed over HTTP. On the trusted gateway host, run `node canva-backend/session-cli.mjs issue OWNER HOURS` with CARDLAB_DATABASE set. HOURS defaults to 1 and may be 1–168. Use a stable owner identifier when replacing an expired session to retain existing design associations. Transfer the printed bearer token privately to Android; never log or share it. To revoke, run `node canva-backend/session-cli.mjs revoke` and supply the token on stdin. Longer sessions increase exposure if stolen. Local Node services use operator profiles.
The OAuth callback supports the session-bound browser claim used by current Android clients and the manual exchange ticket used by older clients.
Do not expose publicly until operator provisioning, proxy security and live Canva compatibility have been verified.

### Connect a v0.1.7 phone

Deploy this version on your HTTPS gateway. Keep the SQLite database and encryption key on persistent private storage. Configure the Canva client ID, secret, export host allowlist and exact HTTPS callback as described above.

On the gateway host, run the following under the same database configuration, replacing the owner and URL. Keep the printed profile private. It contains a bearer credential.

~~~sh
node canva-backend/session-cli.mjs profile OWNER 24 https://your-gateway.example
~~~

In Card Studio, select the desired face, open Canva, expand Connected Canva settings, paste the profile, and select Import profile. Select Connect Canva, authorize in the browser, and return to CardLAB. The phone claims the browser callback with the same gateway session. Older gateway versions can still use a manually transferred ticket. Profile sessions renew during use within a 30-day hard limit and must be replaced if they expire. Operators can revoke a profile session using the existing revoke command. Manual PNG import is available without a gateway.
