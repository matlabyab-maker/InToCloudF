# InToCloudF

A minimal Android app for managing one Cloudflare Worker entry file: `index.js`.

## Main operations
- **Connect**: checks access to the named Worker by reading its versions.
- **Select index.js**: selects the local file. The display name must be exactly `index.js`.
- **File Info**: displays local file size and up to five Cloudflare version records.\n- **Save Current index.js**: downloads the current Worker script from Cloudflare and opens Android’s save-location picker with `index.js` as the suggested filename.
- **Replace**: uploads a new Worker version using Cloudflare's Version Upload API. This does **not** deploy it.
- **Deploy**: deploys the pending version to 100% of traffic.

The app has no separate Configuration Check screen. Configuration safety checks run automatically during Replace and Deploy. Saving the current script is read-only and does not change the Worker.

## Cloudflare token
Create an API Token scoped to the intended account with:
- Account / Workers Scripts / Read
- Account / Workers Scripts / Write

Use the narrowest account scope available. Never paste the token into GitHub, source files, or public messages.

The app keeps the token in memory only; it does not save it to disk. Re-enter it after restarting the app.

## Worker format
This app uploads `index.js` as an ES module (`application/javascript+module`) and uses `main_module: index.js`. It is intended for an existing module-format Worker. It does not edit Worker bindings, routes, domains, or Secret values.

## Configuration-safe replacement
Before uploading a new `index.js`, InToCloudF reads the Worker settings and refuses to continue if it cannot retrieve the current bindings list. It sends Cloudflare's `keep_bindings` metadata for supported binding types so existing environment variables, Secrets, Workers AI and other bindings can be retained from the previous upload.

After Replace, the app checks the staged version's binding metadata and blocks Deploy if the expected bindings cannot be verified. Replace still does not deploy automatically. The standalone Configuration Check button was removed to keep the interface simple; these protections remain automatic.

The Cloudflare API token needs account-scoped **Workers Scripts Read** and **Workers Scripts Write** permissions. If a Secret or binding was already deleted before using this version, `keep_bindings` cannot recreate it; restore it once in the Cloudflare dashboard first.

## Build
The GitHub Actions workflow builds on every branch push and supports manual dispatch. It uses JDK 17 and Gradle 8.9:
`gradle :app:assembleDebug`

## Important
A successful API response confirms Cloudflare accepted the deployment request, not that every edge location has already finished propagating it.
\n\n## Save the current Worker script\nUse **Save Current index.js** to fetch the current script content from Cloudflare and save it through Android’s system file picker. The operation only downloads the main script content; it does not modify or deploy the Worker. The API token must have an accepted Workers Scripts read permission.\n