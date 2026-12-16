# Studio v0.2.10 handoff

## Acceptance
- Check front and rear, linked and unlinked, in all four appearance modes.
- Healthy connection: Create in Canva or Edit in Canva / Refresh artwork; advanced options collapsed.
- Disconnected: actionable authorization; unknown status is not proof of expired credentials.
- More options retains templates, manual dimensions/instructions, PNG import, device and connection management.
- Confirm pending export resume, unlink, replacement confirmation and undo.
- Check library creation, editing, rename, duplicate, delete and print queue.
- Print the existing acceptance sheet at actual size; geometry, renderer and persisted design format are unchanged by this usability pass.

## Proposed coordination with playlist editing specialist
Use the existing playlist ID as the association. After a successful playlist update, expose an optional action to open its linked Studio design and regenerate the rear tracklist from the authoritative ordered titles. Do not silently overwrite artwork, automatically modify the front, detach Canva links or alter queued print snapshots. Preserve undo and require replacement confirmation. If metadata cannot be retrieved, retain the existing manual input fallback. Do not introduce a second playlist store.

This is a proposed integration contract, not an implemented cross-module callback. Lead developer and playlist specialist should agree on navigation and refresh timing before wiring it.

No version bump, main merge, publication or gateway deployment in this branch.
