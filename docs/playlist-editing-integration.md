# Playlist editing integration

Branch: feature/playlist-editing. Base: ui/v0.2.0.
Implementation checkpoint: 559cfcc. Android CI #308 passed at 0629ced; later revisions require validation.

## Lead integration
- Offer Edit playlist in Library long-press and overflow for owned MYO playlists only.
- Open PlaylistEditSession.open(gateway, cardId, accountKey, currentAccount).
  Supply a gateway bound to the original account across token refresh, and a live account identity callback. Close/cancel the editor on account change.
- Use PlaylistEditHost with rememberPlaylistEditAudioPicker(existing AudioPreparation).
- Pass the existing AudioProcessingEngine and a suspend reviewSpotify callback returning an approved PlaylistReview or null on cancellation. Route the existing review UI back to this callback rather than enqueueing a publication job. Preserve the editor composition while reviewing, or retain its session explicitly.
- Keep allowLiveSave false until the controlled acceptance test is ready. On verified save, refresh Library and return to the original card. Do not write NFC.
- Notify Studio of changed track titles/order after verified save; coordinate regeneration of tracklist labels without changing print dimensions.

## Acceptance
Use a disposable owned MYO playlist, record its original ID, cover, ordered tracks and physical card association.
1. Open, reorder, rename, remove, cancel; confirm cloud content unchanged.
2. Add local audio and approved Spotify selections; confirm no new playlist appears.
3. Replace a recording; save explicitly. Verify original ID, order, hashes, artwork, unrelated metadata and playback on existing physical card.
4. Test concurrent remote edit, expired login, account switch, interrupted upload, ambiguous save and reload. Never blindly retry a write.
5. Confirm ordinary Spotify playlist creation and existing Studio/NFC flows still work.

## Limitations
Only linear single-audio chapters with Yoto hash references are supported. Live server normalization may cause strict verification to report uncertainty. Conflict detection is not an atomic server-side compare-and-swap. Temporary import sessions are not process-death resumable; uploaded recordings may remain after cancellation. Local picker currently selects one file. Existing review UI and Library navigation require lead integration. No live write, release or merge has been performed.
