# Studio editor and Canva onboarding handover

## Phase 2 live setup

In the Canva Developer Portal, open the existing integration's **Outside Canva > Configuration**. Turn on **Return navigation** and set **Return URL** to `https://cardlab-canva.joshlwilson87.workers.dev/canva/return`. Keep the existing OAuth callback at `/oauth/callback`. After a separately authorized Worker deployment, set `CANVA_RETURN_NAVIGATION=true` as a Worker text variable. Older private gateways continue to open Canva and offer **Update artwork**. [Canva return navigation](https://www.canva.dev/docs/apps/rest-apis/return-navigation-guide/)

A Canva edit URL carries a random correlation state. The gateway verifies Canva's signed JWT against its hosted keys and matches the audience, identity, team, design and short-lived state before accepting a callback once. The Android browser link only opens Card Studio. It conveys no authenticated data. The app checks the gateway with the initiating session and its encrypted checkpoint, matches the current project, face and linked design, and asks before replacing layers. The return checkpoint lasts up to two hours.

On Android, test front and rear independently. Open Canva, make a visible edit, choose Canva's return action, then tap **Open CardLAB**. Cancel the import once and confirm the artwork stays in place. Repeat and import, then undo. Kill the CardLAB process while Canva is open and repeat the return. Switch faces, unlink or change the linked design, and check that the old return cannot apply to the new selection. Repeat offline or on the old private gateway and use **Update artwork** or manual PNG import when needed. Exercise Back, Save, native layer editing, snapping, appearance settings and the print queue on the device.
