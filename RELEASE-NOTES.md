# CardLAB 0.1.13

## Faster playlist review
- Approve or skip tracks directly using visible, reversible checkboxes.
- Enable Focus review to advance automatically through unresolved tracks.
- Improved local recording suggestions for artist/title filename order and presentation-only labels. Review inferred matches before approving.

## Faster local audio import
- Choose a persistent audio download folder, then import and match its audio in one tap.
- Existing individual and batch file pickers remain available.
- Folder scans are limited to the selected directory and do not acquire remote recordings.

## Source audio cleanup
- Completed, verified jobs offer explicit confirmation before deleting eligible original recordings.
- Saved drafts, active review references, unfinished jobs and account boundaries protect needed files.
- Optional folder cleanup access can be enabled or disabled. Providers may refuse deletion; CardLAB reports retained files.
- Cleanup does not delete the Yoto playlist or cloud audio.

## Artwork
- Reuse embedded local track artwork as a playlist cover.
- Artwork editing now reports the failing operation and HTTP status when available.
- The previously reported artwork failure is not yet confirmed resolved.

## Trial validation
Automated checks have passed for the feature commits. Physical-device validation is still required for folder access, deletion, review controls, and Yoto artwork updates. Test deletion using disposable source copies first.
