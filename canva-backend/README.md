# CardLAB Canva gateway
Deployment-independent contract. No service is deployed by this commit.

All Android requests require a short-lived CardLAB bearer session. The server must validate the session, associate it with a single Canva account, and enforce ownership of every design, job, and download ID. Never accept arbitrary upstream URLs from clients.

POST /designs {title,width,height,assetId} -> {id,editUrl}
POST /designs/:id/exports {format:"png"} -> {jobId}
GET /exports/:jobId -> {status,downloadId?}
GET /downloads/:downloadId -> image/png (max 25 MiB)

OAuth: server-generated state and PKCE verifier, single-use state with expiration, HTTPS callback, server-side token exchange, encrypted token storage. Mobile login requires a separate one-time exchange bound to the initiating app session. No client secret in mobile app. No unauthenticated Canva proxy.

Implementation must use durable ownership and session storage, atomic refresh-token rotation, request timeouts, rate limiting, and safe upstream export URL retrieval. Hosting and account authentication remain to be selected.

## Local service
Node 22+; run `node --test canva-backend/*.test.mjs` from the repository root.
Start with `node canva-backend/start.mjs` after setting environment variables:
- CANVA_CLIENT_ID and CANVA_CLIENT_SECRET: registered integration credentials.
- CANVA_REDIRECT_URI: registered HTTPS URL ending exactly in /oauth/callback.
- CARDLAB_VAULT_KEY: persistent random 32-byte key encoded as 64 hex characters.
- CARDLAB_DATABASE: absolute path to a private persistent SQLite database.
- CANVA_EXPORT_HOSTS: comma-separated exact, independently verified Canva export hostnames.
- PORT: optional loopback port (default 8787).

Never commit these values. Restrict database and key access; preserve the key across restarts.
The server binds only to 127.0.0.1. A TLS reverse proxy is required for remote access.
Do not log authorization headers, callback query strings or export URLs.
The service limits global request rate and concurrent handlers; configure per-client limits at the proxy.
Run a single service process; distributed token rotation and coordination are not implemented.
Session issuance is deliberately not exposed over HTTP. On the trusted gateway host, run `node canva-backend/session-cli.mjs issue OWNER HOURS` with CARDLAB_DATABASE set. HOURS defaults to 1 and may be 1–168. Use a stable owner identifier when replacing an expired session to retain existing design associations. Transfer the printed bearer token privately to Android; never log or share it. To revoke, run `node canva-backend/session-cli.mjs revoke` and supply the token on stdin. Longer sessions increase exposure if stolen. Automatic renewal and public account registration are not implemented.
OAuth callback currently returns a manual exchange ticket; verified Android app links are future work.
Do not expose publicly until operator provisioning, proxy security and live Canva compatibility have been verified.
