# Shared YouTube metadata gateway

## Integration contract

Extend the existing Worker/router with authenticated metadata status and search routes. Keep MusicBrainz-first lookup and Android recording ranking unchanged. Return only public video metadata in the existing YouTube videos response shape; never proxy arbitrary URLs or expose the upstream key. Local API key and manual search remain alternatives.

## Security and quota boundaries

Use existing session authentication and owner limits. Authentication alone is insufficient when public enrollment is enabled: shared family quota must additionally require an explicit operator-controlled owner allowlist. Deny by default. Do not rely on client-provided owner identifiers. Store YOUTUBE_API_KEY as a Worker secret restricted to YouTube Data API v3. Never log keys or bearer tokens. Use bounded search input, fixed upstream hosts, bounded responses, timeouts, and shared expiring cache. Do not cache authentication failures or transient upstream errors. Add quota cooldown and a conservative shared search budget before enabling production access.

## Android and UI coordination

Preserve local key configuration and manual public video search. Expose shared availability and failure status to the lead developer for a single playlist-level actionable notice, rather than changing review layout independently. Preserve Spotify and Canva behavior. No version bump, release, or merge from this branch.

## Deployment (provisional)

Operator enables YouTube Data API v3 in Google Cloud, creates an API-restricted key, configures the Worker secret and approved family owners, and deploys only after tests and integration review. Exact commands and any storage migration will be documented with implementation. Do not deploy or enable the endpoint yet.
