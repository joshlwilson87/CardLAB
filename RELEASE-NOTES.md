## v0.2.9 — Family beta

- Home, Library, Create, Cards and Studio make it easier to find recent content and resume unfinished work. Library adds search, filters, sorting, rename and delete. Playlist details put card writing and label design first.
- Share a Spotify show or episode to CardLAB to find its public RSS feed. Open Yoto's podcast creation page with the feed ready to paste, or build a curated episode collection in CardLAB.
- See which Spotify account is connected, switch accounts, and use the improved local audio picker. Each phone keeps its own drafts, designs and settings.
- Studio adds a streamlined editor, self-service Canva connection when the gateway is configured, and editable rear labels with tracklists that adapt to the available space. Existing designs and actual-size printing are supported.

## v0.2.8

- Share a Spotify podcast show or episode to CardLAB, or paste its link under Create → Podcasts. CardLAB looks for the publisher’s public RSS feed and asks you to choose when the match is uncertain.
- Open Yoto Make Your Own with the feed ready to paste for a live podcast, or use it to build a curated collection in CardLAB. Manual RSS entry remains available.

## v0.2.7

- Settings can reset all local NFC records, including old donor flags, write history and recovery journals. Connections and other app data are preserved. No physical card is changed.

## v0.2.6

- Manage compatible, unprotected generic cards with existing NDEF content after confirmation, even without a prior write record. Experimental playlist writing checks the current connected MYO library.

- Shared hardware, destination and NDEF read-back checks for format, reset and assignment, with Yoto link validation kept at the content boundary.
- Keep verified destination evidence by card UID without storing or comparing old content fingerprints for authorization. Existing records and recovery journals are supported.

## v0.2.5

- Reassign a populated, previously verified generic NFC destination directly, without an intermediate reset. Reset, direct writing and donor-assisted writing check the same destination evidence and require confirmation before replacing existing data.
- Recognize safely bounded NFC Forum Type 2 NDEF layouts written by other apps, including NULL padding and optional terminators. Hardware locks, protected donors without a destination record, and unsupported layouts remain protected.
- Technical details report hardware write restrictions and CardLAB policy separately from the detected NFC content.

## v0.2.4

- Persist verified NFC destination records before reporting success.
- Journal authorised NFC writes for restart recovery and migrate existing UID-bound records.
- Show hardware checks, donor protection, destination evidence and residual data in Technical details.
- Missing historical destination records cannot be reconstructed from playlist history alone; genuine donor protection remains in place.

# CardLAB 0.2.3

- Reuse a compatible generic NFC card that CardLAB previously verified writing to and another app subsequently erased. CardLAB checks the tag's hardware and its saved destination record, then asks you to confirm before writing if the card was previously marked as a donor. Use Reset reusable card if you want to clear the whole user area before writing again.
- A verified reset keeps the card's reusable identity and clears its previous content association. Genuine donors, locked cards, malformed contents and unknown protected cards remain guarded.
- Playlist details offer the same card-writing actions from Library and Playlist Jobs. Experimental Write to blank appears when the playlist is in the connected library and its NFC link fits the card.

- Playlist details now put card writing and label design before an expandable track list. Completed jobs open the same playlist screen.
- Reset reusable card is directly accessible from Cards; Home no longer duplicates the create action when a draft is available.
