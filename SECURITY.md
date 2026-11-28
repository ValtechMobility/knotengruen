# Security policy

## Reporting a vulnerability
Please report vulnerabilities privately to [github-security@valtech-mobility.com](mailto:github-security@valtech-mobility.com). Do not open public issues, pull requests or
discussions for vulnerabilities. Include the affected module and version or commit, the platform (Android, JVM,
Node.js), and steps or a minimal flow that reproduce the problem.

Knotengruen is provided as is, without a support commitment (see the [README](README.md#disclaimer)); there is no
guaranteed response time.

## Supported versions
Only the latest release is supported.

## Security notes for users
- **The admin API and the editor have no authentication.** Node-RED's `adminAuth` is not supported
  ([compatibility.md](docs/reference/compatibility.md#2-unsupported-features), row "Admin API"). The admin
  (`admin-api` / `admin-embed`) is meant for development and debugging; do not ship it in production builds
  ([embedding guide](docs/user/embedding.md)).
- **The admin binds to loopback (`127.0.0.1`) by default**; binding other interfaces is opt-in
  ([compatibility.md](docs/reference/compatibility.md#admin-api--editor), row "`AdminServer.start` default bind"). It
  must not be exposed to untrusted networks. It also validates the `Host` and `Origin` headers against DNS rebinding
  and cross-site requests (row "`Host` / `Origin` validation"), but on Android every installed app can reach
  `127.0.0.1`, so loopback is not a trust boundary against local apps
  ([getting started](docs/user/getting-started-android-jvm.md#4-android-demo-app-editor)).
- **Credentials are stored unencrypted** (`flows_cred.json`, `credentialSecret` is not supported; encrypted Node-RED
  credential files are rejected). Protecting the storage directory, for example app-private storage on Android, is the
  host's responsibility ([compatibility.md](docs/reference/compatibility.md#2-unsupported-features), row
  "Credentials"; [embedding guide](docs/user/embedding.md#1-flow-storage-context-and-lifecycle)).
