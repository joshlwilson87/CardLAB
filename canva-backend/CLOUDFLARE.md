# CardLAB Canva on Cloudflare Workers Free

The provisioned Worker is `cardlab-canva` and the D1 database is `cardlab-canva-db`. The Android profile uses `https://cardlab-canva.joshlwilson87.workers.dev`. The Canva redirect URI remains `https://cardlab-canva.joshlwilson87.workers.dev/oauth/callback`. The Worker shares the standalone gateway's API, including bearer authentication, browser callback and claim, template discovery, Autofill jobs, editor links and PNG retrieval.

## From your Android phone

1. **Cloudflare.** In the account that owns the Worker, confirm **Workers Free** and copy the **Account ID** from **Workers & Pages**. Under **My Profile > API Tokens > Create Token > Create Custom Token**, grant **Account > Workers Scripts > Edit** and **Account > D1 > Edit**, restricted to that account. Copy the token privately. [Cloudflare token setup](https://developers.cloudflare.com/fundamentals/api/get-started/create-token/)
2. **GitHub.** In **CardLAB > Settings > Environments**, open or create `canva-gateway`. Under **Deployment branches and tags**, use **Selected branches and tags** and add the branch rule `studio/v0.2.3`. Add the values below to that environment. Use Chrome's **Desktop site** option if the mobile layout hides the editor or settings. [Open GitHub environments](https://github.com/joshlwilson87/CardLAB/settings/environments)

   | Add as | Name | Value |
   | --- | --- | --- |
   | Variable | `CLOUDFLARE_ACCOUNT_ID` | Account ID from Cloudflare |
   | Secret | `CLOUDFLARE_API_TOKEN` | Scoped Cloudflare token |
   | Variable | `CANVA_CLIENT_ID` | Client ID from the Canva Developer Portal, if the Worker does not already have it as a secret |
   | Secret | `CANVA_CLIENT_SECRET` | Client secret from Canva, if the Worker does not already have it as a secret |
   | Secret | `CARDLAB_PROFILE_TOKEN` | For provisioning, generate a fresh random 43-character password using letters and digits in your phone's password manager. Keep it there for Card Studio. |
   | Variable, optional | `CARDLAB_OWNER_ID` | Existing owner ID to retain that owner's Canva design links. New gateways can use the default `cardlab-studio`. |

3. **Authorize.** Open the [operator request editor](https://github.com/joshlwilson87/CardLAB/edit/studio/v0.2.3/canva-backend/operator-request.txt). For the first deployment and phone profile, change the line from `none 0` to `deploy-and-provision 1`. If a request already exists, use the next number. Commit only that file directly to `studio/v0.2.3` with the exact title **Authorize Canva gateway operation** and leave the description blank. This commit is the authorization. **CardLAB Canva Worker** runs verification before the operation. [Open Actions](https://github.com/joshlwilson87/CardLAB/actions/workflows/canva-worker.yml)
4. **Connect.** Once the operation succeeds, open **Card Studio > Canva > Connected Canva settings > Manual gateway settings**. Enter `https://cardlab-canva.joshlwilson87.workers.dev` as **HTTPS gateway** and paste the same 43 characters into **Gateway session**. Tap **Save connection**, then **Connect Canva**. After verifying the profile, remove `CARDLAB_PROFILE_TOKEN` from GitHub and retain it privately in your password manager if you need to revoke it later.

A first deployment uses `deploy-and-provision` for both steps, or `deploy` for deployment alone. To activate a fresh bearer later, update the environment secret and request `provision` with the next number. To revoke a bearer, set that same secret to the bearer you want to revoke and request `revoke` with the next number. These two operations write to D1 without redeploying the Worker. Each profile starts with a 24-hour window and can renew on use for up to 30 days.

For shared YouTube metadata, use `deploy-metadata` after adding the restricted `YOUTUBE_API_KEY` as a Worker secret. This requires the existing Canva vault and D1 binding, inherits Worker variables, skips migrations and verifies the metadata route remains closed. It reports only counts of active owners and profiles.

Use `enable-family-metadata` only after the operator confirms the owner of the existing private family profiles. It verifies an active profile for that owner, writes its identifier directly into the Worker secret and checks auth rejection, search and cache reuse with disposable sessions. It stops if an allowlist already exists. Confirm additional owners separately and configure their exact IDs privately in Cloudflare. [Shared metadata deployment](https://github.com/joshlwilson87/CardLAB/blob/ui/v0.2.0/docs/shared-metadata-api.md#deployment-after-lead-approval)

Use a phone password manager with a cryptographic generator. If it cannot generate exactly 43 characters, generate a longer random string using letters and digits and keep its first 43 characters. The bearer belongs in the environment **secret** and the phone's password manager. The request file contains only an action and a number. The workflow sends only the bearer hash to D1 and does not publish a downloadable profile. A failed profile smoke check after a successful write may leave the profile registered. Try the bearer in Card Studio or use `revoke` before replacing it.

## What the workflow configures

The workflow discovers the database UUID by its exact name in the configured Cloudflare account, sets the `DB` binding, applies remote D1 migrations, and deploys with Wrangler. It sets the registered callback, Brand Template flag, disabled public enrollment flag, rate limits and cleanup trigger, and checks that the live Worker can read a disposable bearer from D1. It uses Canva's documented `export-download.canva.com` when no export host allowlist exists. Calling the D1 control plane keeps provisioning out of the Worker API. The legacy workstation CLI remains available for SQLite cutover.

On a new gateway, the runner generates a cryptographically random 32-byte vault key and passes it to Wrangler in a private, temporary secrets file. The resulting key lives in the Cloudflare Worker secret `CARDLAB_VAULT_KEY`. The file is removed after the deploy and the key never appears in GitHub input, logs, artifacts or chat. Subsequent deployments inherit that secret. If encrypted D1 data exists and the key is missing, deployment stops until the original key is restored. A Cloudflare Worker secret is write-only. Retain the Worker and its deployments to preserve this key. For an existing gateway with a separately held key, keep that backup in your password manager. [Canva export host](https://www.canva.dev/docs/connect/api-reference/exports/get-design-export-job/)

GitHub requires the workflow to exist on the default branch to show the manual **Run workflow** control. The branch-local request file provides phone authorization while development stays on `studio/v0.2.3`. Only a current single-commit edit to that file with the exact title and next request number can reach the operator job. Usual code pushes run verification only. [GitHub workflow event requirements](https://docs.github.com/en/actions/reference/workflows-and-actions/events-that-trigger-workflows#workflow_dispatch)

## Optional SQLite cutover

If a previous standalone gateway already holds Canva links, finish its jobs, stop it and back up its SQLite database. Keep the original vault key. Restore that key directly as the Worker secret before deploying, so the import's encrypted credentials remain readable. After the D1 migration, use the existing trusted-workstation import if that database needs migrating.

```sh
cd canva-backend
npm ci
npx --no-install wrangler login
export CLOUDFLARE_D1_DATABASE_ID='paste-the-d1-database-uuid'
node worker/operator.mjs migrate-sqlite /absolute/path/to/gateway.sqlite
```

The import preserves durable design IDs, encrypted credentials and unexpired profiles and skips existing D1 keys. Provision the phone against the Worker using the same owner ID. Restart any pending OAuth, export, download and Autofill jobs.

## Free plan budget

| Resource | Free allowance | Gateway use |
| --- | --- | --- |
| Worker requests and compute | 100,000 requests/day, 10 ms CPU/invocation, 128 MB/isolate | Network and D1 waits are separate from CPU time. The Worker uses native Node-compatible SHA-256, secure randomness and AES-256-GCM. It caps JSON buffers and streams PNGs. Production CPU margins are an acceptance check. |
| Worker ingress and outbound calls | 100 MB request body on Free, 50 subrequests/request, six simultaneous outgoing connections | Normal Android JSON is capped at 16 KiB. Autofill allows 720,000 bytes of JSON, including at most 700,000 Base64 characters (525,000 JPEG bytes). The heaviest route uses fewer than 20 calls even counting three rate checks, D1 and Canva. Upstream calls are sequential. |
| PNG export | Streaming response | Exact HTTPS host allowlist, no redirects, PNG MIME and IHDR validation, at most 8,000 px per side and 25 million pixels. A running byte limit errors the stream above 25 MiB, including when the CDN omits Content-Length. Android still validates the downloaded artwork before importing. |
| D1 | 5 million rows read/day, 100,000 rows written/day, 500 MB per database, 5 GB per account, 50 D1 queries per Worker invocation | Primary-key reads and indexed, bounded cleanup. D1 stores metadata, not artwork. The cleanup trigger removes at most 200 expired records and 50 expired leases per run. Allow headroom for lease writes, other Workers and indexes. |
| Rate limiting | Worker binding counters are per Cloudflare location and approximate | 120 requests/min per IP, 120/min per authenticated owner and 600/min per location for this gateway. D1 gives each owner one active write lease across locations. Contention returns 429 with a short retry interval. Platform quota exhaustion can pause the gateway on Free. |

Keep the account on Workers Free to enforce the zero-cost boundary. The deploy uses Workers, D1, a Cron Trigger and Worker rate-limit bindings, with no paid storage, compute, logging, domain or external service. The repository uses standard hosted runners for GitHub Actions. Local Workerd tests exercise the maximum JPEG and streamed PNG, encryption and refresh behavior. They do not reproduce edge CPU accounting or prove the account's plan. [Worker limits](https://developers.cloudflare.com/workers/platform/limits/) · [Worker pricing](https://developers.cloudflare.com/workers/platform/pricing/) · [D1 limits](https://developers.cloudflare.com/d1/platform/limits/) · [D1 pricing](https://developers.cloudflare.com/d1/platform/pricing/)

## Live acceptance

1. Call `GET /session/status` on the gateway without a bearer. Expect 401. Issue a private profile, import it on an Android device and verify the gateway reports the session as reachable before Canva is connected. Revoke a disposable profile and verify it returns 401.
2. Select **Connect Canva**, approve all seven scopes, and return from the registered HTTPS callback to Studio. Confirm the same session claims the authorization and the callback cannot be reused. Publish or choose the Phase 1 one-page template with `playlist_title` and optional `playlist_cover`. [Template setup](../CANVA-INTEGRATION.md)
3. Browse and select the template, create with a playlist title and cover, edit in Canva and retrieve the PNG. Repeat for the other face. Reopen the project and verify each face's Canva link opens independently, each import replaces only its face, and native editing, manual PNG import and print sizing work.
4. Exercise a large playlist cover and PNG. In Cloudflare's aggregate Worker metrics check requests, failure outcomes and CPU time during OAuth, Autofill and export. In D1 check daily rows read and written and database size. A Worker resource-limit failure at pilot volume needs investigation before wider use.
5. Verify expired or revoked profiles and a different owner cannot retrieve the design or its exports. An interrupted refresh can require **Reconnect Canva**. A durable marker prevents reuse of a refresh token when Canva may have rotated it before the new credentials were saved.

If the live export URL differs from Canva's documented example, inspect only the hostname in **D1 > cardlab-canva-db > Console** immediately after requesting an export, before the five-minute download ticket expires. Verify the host with Canva before adding it to the allowlist.

```sql
WITH hosts AS (
  SELECT substr(json_extract(value, '$.url'), 9) AS after_scheme
  FROM records
  WHERE key >= 'download:' AND key < 'download;'
    AND json_extract(value, '$.url') LIKE 'https://%'
)
SELECT DISTINCT substr(after_scheme, 1, instr(after_scheme || '/', '/') - 1) AS export_host
FROM hosts;
```

For recovery, Cloudflare **Workers & Pages > cardlab-canva > Deployments** can roll back the Worker version. The initial D1 schema is additive. Retain the database, vault secret and original SQLite backup until the live acceptance passes.
