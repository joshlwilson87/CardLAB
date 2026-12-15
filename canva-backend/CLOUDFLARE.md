# CardLAB Canva on Cloudflare Workers Free

The provisioned Worker is `cardlab-canva` and the D1 database is `cardlab-canva-db`. The Android profile uses `https://cardlab-canva.joshlwilson87.workers.dev`. The Canva redirect URI remains `https://cardlab-canva.joshlwilson87.workers.dev/oauth/callback`. The Worker shares the standalone gateway's API, including bearer authentication, browser callback and claim, template discovery, Autofill jobs, editor links and PNG retrieval.

## Cloudflare dashboard setup

1. Open the account that owns both resources. Under **Workers & Pages > Plans**, confirm **Workers Free**. Use the existing `workers.dev` route under **Workers & Pages > cardlab-canva > Settings > Domains & Routes**. The Wrangler configuration enables that route and disables version preview URLs.
2. Open **Storage & databases > D1 SQL Database > cardlab-canva-db** and copy the **Database ID** UUID from its details. Copy the **Account ID** from the Workers & Pages overview. In **Workers & Pages > cardlab-canva > Bindings**, the D1 connection must point to `cardlab-canva-db` with variable name `DB`. Wrangler sets this binding from the UUID during deployment. If adding it manually, use **Add binding > D1 database**, enter `DB`, and select the existing database. Use the repository migration to create the schema.
3. Open the Worker's **Settings > Variables and Secrets > Add**. Set the following values. Wrangler retains dashboard text variables through `keep_vars` and deploys the callback and feature switch from the repository.

   | Name | Type | Value |
   | --- | --- | --- |
   | `CANVA_CLIENT_ID` | Secret | Client ID of the registered Canva integration |
   | `CANVA_CLIENT_SECRET` | Secret | Client secret from Canva |
   | `CARDLAB_VAULT_KEY` | Secret | Stable 64-character hex key for AES-256-GCM. Generate privately with `openssl rand -hex 32` for a new database. Reuse the exact old key when importing encrypted credentials. |
   | `CANVA_EXPORT_HOSTS` | Text | Start with `export-download.canva.com`, the documented example. Add any other independently verified exact Canva export hostnames, comma-separated. |
   | `CANVA_REDIRECT_URI` | Wrangler text variable | `https://cardlab-canva.joshlwilson87.workers.dev/oauth/callback` |
   | `CANVA_BRAND_TEMPLATES` | Wrangler text variable | `true` |

   Save the dashboard values and back up the vault key privately. A replacement key cannot decrypt existing Canva credentials. Keep Worker invocation logs and tracing disabled to avoid recording OAuth callback URLs. The deployment supplies the three Worker rate-limit bindings and a ten-minute cleanup trigger. [Canva export reference](https://www.canva.dev/docs/connect/api-reference/exports/get-design-export-job/) · [Worker rate limiting](https://developers.cloudflare.com/workers/runtime-apis/bindings/rate-limit/)

## GitHub deployment

In Cloudflare **My Profile > API Tokens > Create Token > Create Custom Token**, grant account permissions **Workers Scripts > Edit** and **D1 > Edit**. Restrict resources to the account above. In **CardLAB > Settings > Environments**, create `canva-gateway`. In its deployment branches policy, allow `studio/v0.2.3`. Add the environment secret `CLOUDFLARE_API_TOKEN` and the two environment variables `CLOUDFLARE_ACCOUNT_ID` and `CLOUDFLARE_D1_DATABASE_ID`. Use the D1 UUID and Worker account ID from the same Cloudflare account. [API token setup](https://developers.cloudflare.com/fundamentals/api/get-started/create-token/) · [GitHub environment configuration](https://docs.github.com/en/actions/how-tos/deploy/configure-and-manage-deployments/manage-environments)

The **CardLAB Canva Worker** workflow tests the Worker, applies the migration to local D1 and dry-runs Wrangler on pushes to this branch. Production deploy requires a separate, explicit push on that branch with the exact head commit message below. This works during the pilot while the workflow lives on the Studio branch. The deploy job reruns verification first, then applies remote migrations and deploys the exact tested commit using environment credentials. The Android workflows are separate.

```sh
git switch studio/v0.2.3
git pull --ff-only origin studio/v0.2.3
git commit --allow-empty -m "Deploy CardLAB Canva gateway"
git push origin studio/v0.2.3
```

On the deployment run, check that both **verify** and **deploy** finish successfully. Confirm the Worker shows `DB`, the three rate-limit bindings and the cleanup cron. The repository's all-zero D1 UUID is for local tests only. The workflow renders the actual UUID into a gitignored Wrangler config and checks it before the remote migration. The Worker files, Android release jobs and Canva credentials have separate configuration.

## Operator profiles and optional SQLite cutover

Run on a trusted workstation with Node 22 or newer. Use the same D1 UUID entered in the GitHub environment.

```sh
cd canva-backend
npm ci
npx --no-install wrangler login
export CLOUDFLARE_D1_DATABASE_ID='paste-the-d1-database-uuid'
node worker/operator.mjs profile owner-id 24
```

Keep the one-line profile private and paste it into Card Studio's **Canva > Connected Canva settings > Import profile**. The command writes only the bearer hash and ownership/expiry data through Cloudflare's authenticated D1 control plane. Profiles renew on use up to 30 days, subject to the initial 1–168 hour window. Use the same stable owner ID when issuing replacement profiles to retain stored design access. To revoke one, pass its bearer token on stdin in a private terminal.

```sh
read -rs cardlab_session
printf '%s\n' "$cardlab_session" | node worker/operator.mjs revoke
unset cardlab_session
```

For an existing Node gateway, finish in-progress jobs, stop the old gateway and back up its SQLite database. Set the Worker vault secret to the original key. After D1 migrations, import into D1 before connecting phones or creating new designs there.

```sh
node worker/operator.mjs migrate-sqlite /absolute/path/to/gateway.sqlite
```

The import preserves durable design IDs, encrypted credentials and unexpired profiles. It skips existing D1 keys so a retry cannot replace live records. Review any pre-existing D1 data before cutover. Import a new Worker profile using the original owner ID on Android. Pending OAuth, export, download and Autofill jobs are tied to the old session or gateway. Restart those jobs on the Worker if needed. Local Studio projects, artwork and links stay on-device.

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
