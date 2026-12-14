# CardLAB 0.2.2

- Playlist review can use the official YouTube Data API v3 when MusicBrainz has no reliable public video link. Add and test your optional key in Settings. CardLAB shows reliable matches, suggestions, missing results and provider errors, including rejected keys and quota limits. Manual links remain intact. Video links and approved audio recordings remain separate.
- Share a public link through the Android share sheet or remember a compatible receiving app. The preferred app appears by name and icon on the share control. Change or reset it in Settings.
- Use **Cards → Card management → Reset reusable card** to clear and verify the user area of an eligible 48-byte MIFARE Ultralight EV1 card. CardLAB checks the card against its verified write before correcting a stale donor flag. Confirm the reset and present the same card again. If contact is lost, resume with that card, even after restarting CardLAB.
- After reset, choose a new playlist. CardLAB keeps hardware security and source protections in place and leaves unknown or changed card data untouched.
