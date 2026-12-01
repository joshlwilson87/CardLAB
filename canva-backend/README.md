# CardLAB Canva gateway
Deployment-independent contract. No service is deployed by this commit.

All Android requests require a short-lived CardLAB bearer session. The server must validate the session, associate it with a single Canva account, and enforce ownership of every design, job, and download ID. Never accept arbitrary upstream URLs from clients.

POST /designs {title,width,height,assetId} -> {id,editUrl}
POST /designs/:id/exports {format:"png"} -> {jobId}
GET /exports/:jobId -> {status,downloadId?}
GET /downloads/:downloadId -> image/png (max 25 MiB)

OAuth: server-generated state and PKCE verifier, single-use state with expiration, HTTPS callback, server-side token exchange, encrypted token storage. Mobile login requires a separate one-time exchange bound to the initiating app session. No client secret in mobile app. No unauthenticated Canva proxy.

Implementation must use durable ownership and session storage, atomic refresh-token rotation, request timeouts, rate limiting, and safe upstream export URL retrieval. Hosting and account authentication remain to be selected.
