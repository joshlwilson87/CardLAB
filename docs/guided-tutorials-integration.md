# Guided tutorials integration

Baseline: 6a2691dabac52656e62c4d9e3e5511ef2329a880 (ui/v0.2.0).
Specialist branch: feature/guided-tutorials. Do not publish or merge independently.

## Lead integration
- Remember one GuideProgressStore and GuideRuntime at the activity Compose root.
- Wrap AppScreen in GuideHost inside the existing CardLabTheme and Surface, including Studio and playlist editor early returns.
- Add an explicit Guides entry on Home, not a first-launch wizard. Preserve existing connection setup.
- Present GuidesScreen with SpotifyGuide.entry, PodcastGuide.entry, StudioGuide.entry and StudioGuide.printEntry, using runtime.savedProgress(entries).
- Start or resume only on explicit user action. Starting Spotify routes through openCreation("spotify"); podcast through navigate(Podcasts); Studio through startStudio(null).
- Resume must route according to saved step: review/creation, Jobs, tracked playlist detail, or Studio. If the tracked playlist is unavailable, offer manual recovery rather than opening an unrelated playlist.
- Pause before opening the menu while a guide is active. Close the menu without automatically resuming.
- Do not change signing, dependencies, print geometry or existing NFC safety.

## Acceptance gates before exposing menu
- Compile and run all tests on integrated revision. CI #351 passed initial controller; later runs require confirmation.
- Verify real spotlight placement, scrolling, keyboard, dialogs, back navigation and four appearance modes.
- Register remaining targets: NFC write, Studio project selection and print export. Check Seal recipient detection against actual package.
- Test Spotify and podcast submission, verified job identity, NFC verification, Canva return and PDF export on device.
- Test pause, replay, process recreation, optional skips and account switching. Do not treat a launched share sheet as proof of external saving.
- Overlay is deliberately non-modal; other controls remain interactive. Missing targets currently show fallback text, not automatic navigation.
- Existing guide definitions and event hooks are not an end-to-end verified feature. Keep menu hidden until integration and acceptance are complete.
