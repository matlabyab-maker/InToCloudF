# InToCloudF

A minimal Android app for one Cloudflare Worker entry file: `index.js`.

## Buttons
- **Connect**: checks access to the named Worker by reading its versions.
- **Select index.js**: selects the local file. The display name must be exactly `index.js`.
- **File Info**: displays local file size and up to five Cloudflare version records.
- **Configuration Check**: reports existing Worker bindings without revealing Secret values.
- **Replace**: uploads a new Worker version using Cloudflare's Version Upload API. This does **not** deploy it.
- **Deploy**: deploys the pending version to 100% of traffic.

## Cloudflare token
Create an API Token scoped to the intended account with:
- Account / Workers Scripts / Read
- Account / Workers Scripts / Write

Use the narrowest account scope available. Never paste the token into GitHub, source files, or public messages.

The app keeps the token in memory only; it does not save it to disk. Re-enter it after restarting the app.

## Worker format
This first version uploads `index.js` as an ES module (`application/javascript+module`) and uses `main_module: index.js`. It is intended for an existing module-format Worker. It does not edit Worker bindings, routes, domains, or Secret values; it preserves existing bindings during version uploads.

## Build
The GitHub Actions workflow builds on every branch push and supports manual dispatch. It uses JDK 17 and Gradle 8.9:
`gradle :app:assembleDebug`

## Important
The app requires an existing Worker name in the selected Cloudflare account. Replace creates a version only; Deploy is a separate explicit action. A successful API response confirms Cloudflare accepted the deployment request, not that every edge location has already finished propagating it.

## Configuration-safe replacement (v1.1.0)

Before uploading a new `index.js`, InToCloudF now reads the Worker settings and refuses to continue if it cannot retrieve the current bindings list. It sends Cloudflare's `keep_bindings` metadata for supported binding types so existing environment variables, Secrets, Workers AI and other bindings can be retained from the previous upload.

Use **Configuration Check** before Replace to see binding names/types and counts. Secret values are intentionally never shown. After Replace, the app checks the staged version's binding metadata and blocks Deploy if it cannot verify that the binding count has been retained. Replace still does not deploy automatically.

The Cloudflare API token needs account-scoped **Workers Scripts Read** and **Workers Scripts Write** permissions. The app does not need account-wide administrator access. If a Secret or binding was already deleted before using this version, `keep_bindings` cannot recreate it; restore it once in the Cloudflare dashboard first.


### Replace safety correction (1.1.1)
The Replace request now derives `keep_bindings` from the binding types currently attached to the Worker. It does not send `inherit` as a keep-bindings type. Replace uploads a staged version only; Deploy remains a separate action and is blocked until the returned binding list matches the pre-upload binding list.
