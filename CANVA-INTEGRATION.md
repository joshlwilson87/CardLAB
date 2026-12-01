# Canva integration
Target: full deterministic Connect API workflow, not a manual-only substitute.

## Confirmed API contract
See https://www.canva.dev/docs/apps/rest-apis/authentication/
and https://www.canva.dev/docs/apps/rest-apis/reference/designs/create-design/
and https://www.canva.dev/docs/apps/rest-apis/reference/exports/get-design-export-job/
Use custom dimensions, 20 pixels/mm based on printed dimensions including cutting allowance. Standard 1088 x 1720. Validate 40..8000 each and area <=25,000,000; scale down proportionally if needed. Use title <=255 characters. Optional uploaded asset_id can seed a design as flat artwork.
## Security
OAuth authorization code + PKCE, state verification and server-side token exchange. Client secret and refresh tokens never in APK or Git. Backend must authenticate CardLAB user, bind Canva session and ownership, avoid open proxy endpoints, use HTTPS and encrypted token storage. No deployment or cloud provider selected yet.
## Workflow
1. Select design in Canva within Card Studio, choose front/rear, save project.
2. Authenticate via secure backend; create custom design with optional uploaded image.
3. Persist association of project and side to Canva design ID; launch returned edit URL using Android ACTION_VIEW.
4. Return to CardLAB; request PNG export, poll bounded job, download result promptly (URLs expire in 24h), validate MIME, image bounds, size, aspect ratio.
5. Import as full-cover image layer with undo; keep editable Canva design association and original native layers until confirmed replacement. PDF exporter owns cutting border and exact physical dimensions.
6. Reopen and refresh exported image. Manual PNG import remains fallback.
## Registration
Public integration draft for own development if permitted on account; private team integration requires Enterprise. Confirm scopes design:content:write, design:content:read, design:meta:read, asset:write and asset:read as needed.
## Remaining
Choose backend hosting and user authentication, register actual Canva integration, implement server/client, test on real account and Android. Do not claim end-to-end operational yet.
