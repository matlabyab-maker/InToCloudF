# InToCloudF

A minimal Android app for one Cloudflare Worker entry file: `index.js`.

## Buttons
- **Connect**: checks access to the named Worker by reading its versions.
- **Select index.js**: selects the local file. The display name must be exactly `index.js`.
- **File Info**: displays local file size and up to five Cloudflare version records.
- **Replace**: uploads a new Worker version using Cloudflare's Version Upload API. This does **not** deploy it.
- **Deploy**: deploys the pending version to 100% of traffic.

## Cloudflare token
Create an API Token scoped to the intended account with:
- Account / Workers Scripts / Read
- Account / Workers Scripts / Write

Use the narrowest account scope available. Never paste the token into GitHub, source files, or public messages.

The app keeps the token in memory only; it does not save it to disk. Re-enter it after restarting the app.

## Worker format
This first version uploads `index.js` as an ES module (`application/javascript+module`) and uses `main_module: index.js`. It is intended for an existing module-format Worker. It does not edit Worker bindings, routes, domains, secrets, or other settings.

## Build
The GitHub Actions workflow builds on every branch push and supports manual dispatch. It uses JDK 17 and Gradle 8.9:
`gradle :app:assembleDebug`

## Important
The app requires an existing Worker name in the selected Cloudflare account. Replace creates a version only; Deploy is a separate explicit action. A successful API response confirms Cloudflare accepted the deployment request, not that every edge location has already finished propagating it.
