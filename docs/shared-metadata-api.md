# Shared YouTube metadata gateway

## Integration contract

Extend the existing Worker/router with authenticated metadata status and search routes. Keep MusicBrainz-first lookup and Android recording ranking unchanged. Return only public video metadata in the existing YouTube videos response shape; never proxy arbitrary URLs or expose the upstream key. Local API key and manual search remain alternatives.

## Security and quota boundaries

Use existing session authentication and owner limits. Authentication alone is insufficient when public enrollment is enabled: shared family quota must additionally require an explicit operator-controlled owner allowlist. Deny by default. Do not rely on client-provided owner identifiers. Store YOUTUBE_API_KEY as a Worker secret restricted to YouTube Data API v3. Never log keys or bearer tokens. Use bounded search input, fixed upstream hosts, bounded responses, timeouts, and shared expiring cache. Do not cache authentication failures or transient upstream errors. Add quota cooldown and a conservative shared search budget before enabling production access.

## Android and UI coordination

Preserve local key configuration and manual public video search. Expose shared availability and failure status to the lead developer for a single playlist-level actionable notice, rather than changing review layout independently. Preserve Spotify and Canva behavior. No version bump, release, or merge from this branch.

## Deployment (after lead approval)

1. In [Google Cloud Console](https://console.cloud.google.com/apis/library/youtube.googleapis.com), select a project and enable YouTube Data API v3. Create an API key under Credentials and restrict its API access to YouTube Data API v3. Check the project's actual quota before enabling the service.
2. In Cloudflare Workers & Pages, select the existing cardlab-canva Worker. Under Settings > Variables and Secrets, add YOUTUBE_API_KEY as a secret. Add YOUTUBE_ALLOWED_OWNERS as a Worker secret containing a comma-separated list of exact authenticated owner IDs. Do not use bearer tokens, email addresses or guessed identifiers. For legacy provisioned profiles use the actual CARDLAB_OWNER_ID; for public enrollment use the owner stored in D1.
3. To identify existing owners privately, run this read-only query in the existing D1 console:

```sql
SELECT DISTINCT json_extract(value,'$.owner') AS owner
FROM records
WHERE key >= 'session:' AND key < 'session;'
AND expires_at > unixepoch()*1000;
```

Confirm which owners belong to the family before allowlisting. Two devices sharing an owner need only one entry. Never export session records or hashes.
4. Have the lead deploy the integrated revision using the existing authorized Worker deployment process. Preserve the existing vault key, Canva settings and database. No additional D1 migration is needed. Verify both metadata secrets survive deployment. The existing deploy script inherits Worker secrets; do not configure the allowlist as an ordinary dashboard variable. Confirm the bindings after deployment before phone acceptance.
5. On both phones, retain the existing gateway connection and remove any personal YouTube key if shared lookup is desired. Open YouTube video search settings and confirm shared metadata is available.

## Acceptance and rollback

- Missing or invalid bearer: 401; unapproved owner: 403; approved owner: status enabled.
- On each phone review a track not resolved by MusicBrainz. Verify public video suggestions and manual review remain available.
- Repeat the same search on the other phone and confirm cache reuse without extra upstream quota consumption.
- Verify Canva design creation/export and Spotify import still work.
- Confirm disabled or unavailable gateway does not prevent manual selection or a personal key override.
- Remove YOUTUBE_ALLOWED_OWNERS or YOUTUBE_API_KEY to disable shared access. Roll back the Worker revision if necessary; preserve D1 and vault credentials.

The rolling shared budget defaults to 80 uncached searches per 24 hours, with one-hour positive cache, five-minute empty cache and 15-minute upstream quota cooldown. This is an application limit, not a guarantee of Google quota availability. Concurrent uncached searches may receive a short busy response from the D1 lease.

## Playlist specialist handover

The Android provider automatically uses the shared gateway when no personal key is saved. MusicBrainz remains first. The existing VideoLookupStatus values are preserved; KEY_REQUIRED can also mean shared access is not enabled or the device session is invalid. The suspend function sharedYouTubeStatus(context) supplies a user-facing availability string. Do not use hasKey(context) alone as an availability gate. Consolidate provider failures at playlist level, retain manual selection, and avoid repeating setup warnings on each track. No shared navigation changes are included.
