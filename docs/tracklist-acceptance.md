# Rear tracklist print acceptance

Print the [A4 acceptance sheet](tracklist-acceptance.pdf) at **100% / Actual size**. Measure the 50 mm calibration line before measuring either label. Each default label has a 54.4 × 86.0 mm outer print boundary and a 52.4 × 84.0 mm trim after cutting 1 mm inside it. Track text stays at least 2 mm inside the trim. Landscape tracklists rotate within the same label. The sample sheet uses Studio's A4 placement coordinates.

The sheet reads left to right. Its first row has 10, 16 and 24 tracks, and its second row has 32 and 40 tracks. The fixtures include repeated titles, accented Latin text, Japanese text and a title that wraps with a hanging indent.

| Tracks | Text size | Columns | Layout |
| ---: | ---: | ---: | --- |
| 10 | 12 pt | 1 | Portrait |
| 16 | 12 pt | 2 | Landscape |
| 24 | 9 pt | 2 | Portrait |
| 32 | 9 pt | 3 | Landscape, condensed |
| 40 | 8 pt | 2 | Portrait, condensed |

The native Android 35 graphics test renders every rear label through `StudioLayerRenderer` and measures the visible ink against the safe rectangle. The layer adapter also checks the shared text fitter for wrapping, ellipsis and font shrinking. The fixtures verify track order, rear-only replacement, undo, saved layer round-tripping and retention of both Canva links.

## Reproduce the proof

Run `./gradlew :app:testDebugUnitTest --tests '*StudioTracklistRenderTest'` with JDK 17 and SDK 35. This writes the renderer images and sheet placements to `app/build/outputs/tracklist`. Run `python tests/tracklist_acceptance_sheet.py` from the repository root with Pillow and ReportLab installed to assemble the printable sheet. Robolectric can render the labels with native Android graphics, while Android's `PdfDocument` export needs a device. The sample PDF embeds those renderer images at the physical placement sizes.

## Device checks

- Fetch a live Yoto playlist with multiple tracks in a chapter and another with missing titles. Verify titles and ordering against Yoto. Disconnect and enter a list manually.
- Generate on the rear, cancel replacement once, then apply, edit a layer, undo and reopen the saved design. Check the front and both Canva links.
- Export portrait and landscape tracklists from Card Studio on a phone. Print at actual size, measure the scale line and cut boundary, and check the dense sample at its printed size.
