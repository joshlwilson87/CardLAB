# CardLAB approved design assets
Extracted unchanged from CardLab-ui-integrated.zip. Merge into your current project; do not replace its MainActivity, NFC engine, authentication or build files.

- Merge res/ XML resources, resolving any existing theme or icon names. Application manifest should reference @mipmap/ic_launcher and @style/Theme.CardLab (merge attributes only).
- Brand.kt supplies the Compose theme, wordmark and action tiles. Wrap existing content in CardLabTheme.
- Screens.kt is a reference implementation containing Canvas NFC illustrations and playlist row/scan panel. Adapt its callbacks and Playlist/WriteEntry models to your current project; avoid duplicate declarations. Uses existing Compose Material3 and Coil dependencies.
- DESIGN.md is the approved visual specification. Its implementation status refers to the source project, not your current branch.
- Preserve all NFC safety checks and current functional improvements. No new dependencies required if Compose and Coil are already present.
- Assets are native Android vectors and Compose drawing code, not raster screenshots. The approved mockups are more detailed than some supplied components. Android compilation and physical testing remain unverified.
