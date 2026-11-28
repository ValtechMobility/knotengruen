# Upstream baseline

Knotengruen reimplements the behaviour of the **Node-RED® 5.0.8** runtime. Every behaviour, test port, message catalog and golden file in this repository refers to exactly the upstream state below. Use it to compare against the JS implementation, and to diff later Node-RED releases for changes to port.

Snapshot taken: 2026-10-17. Keep this file in sync: anything ported from a different upstream version must be recorded here.

## Node-RED

| Item | Value |
|---|---|
| Git repository | https://github.com/node-red/node-red |
| Tag | `5.0.8` |
| Commit | `935b8d3e12ec8be064f3a72ac6547131f778a7b1` (2026-10-08) |
| Local checkout (gitignored) | `tools/reference/node-red-src` — `git clone --depth 1 --branch 5.0.8 https://github.com/node-red/node-red.git tools/reference/node-red-src` |
| npm install (gitignored) | `tools/reference/node_modules` — `npm ci` in `tools/reference` (lockfile committed) |

### npm packages (from `tools/reference/package-lock.json`)

| Package | Version / integrity |
|---|---|
| node-red | 5.0.8 | `sha512-9+wK6Oqwy3AueSYnSPj8N662NSkD0i3At5WQCsCzbIZY+IdU1fUzfnYq6afLn9O5AGrLT0JxR/bN3jTCYxQosQ==` |
| @node-red/runtime | 5.0.8 | `sha512-pKLISprktb8LFEN/gdA/7cmecBSyj2gXMKOjxh5eb8VwJP2I07nZil9EukXO5uapg0laa6MNcA1hegPPVezeOw==` |
| @node-red/util | 5.0.8 | `sha512-x31FzDsboA09VD9T4qiIxDet0AjXSCeRGm9jYjo0Jts7yyxtIfR9mCaujIQ4Q/hx1ERQo/TtI/JYGTIWRIs7Yw==` |
| @node-red/nodes | 5.0.8 | `sha512-XKk8yT0wjPeltgFVdCxmo69WOCKS/9dSCBpXUv8/0oFtUcabZoAxFEBxwIhulrP8JhF2ks+EE36jYNji2kOhxw==` |
| @node-red/registry | 5.0.8 | `sha512-cOaN+Pfqk87Tq4K4Rilyf5vjlbrR93TF1PeuZ6TnKmwtilcpZH2Ge6fmfvSpnxgHoXU0pNtOGV2Sownur7UV3A==` |
| @node-red/editor-api | 5.0.8 | `sha512-bQBoonM8vo7mjvC1Jd2cD2B9/3zheZup+6H3MgtRARes/rvbXC4IHY98vYbvXBwaNRVNZNHY03daCPsgNPUT+g==` |
| @node-red/editor-client | 5.0.8 | `sha512-ho7ok6CWn83pBNLTR1KHZPhc2T9AI5s16iEnRayJUmdRepmgee1qcEdIMzIATHFxvrAgZsSxHZ+iHfw3ynCndA==` |
| node-red-node-test-helper | 0.3.6 | `sha512-zLmHw6CPcrMvH2SNNKZ0shgD2adbp8W0Kwa86l/lSYWyCOgPnbFSK+IBB7qoEY91zytgSM6RNwVcwITihTkBGA==` |

The editor (`@node-red/editor-client`) and node editor HTML/locales (`@node-red/nodes`) are used **unmodified** at runtime; the admin artifacts (`admin-embed`; the parked Node.js package `knotengruen-admin` did too) use exactly these versions.

### Third-party libraries whose behaviour was ported or reproduced

| Library | Version / integrity | Used by Node-RED for | Ported to |
|---|---|---|---|
| mustache | 4.2.0 | `sha512-71ippSywq5Yb7/tVYyGbkBggbU8H3u5Rz56fH60jGFgr8uHwxs+aSKeqmluIVzM0m0kB7xQjKS6qPfd0b2ZoqQ==` | template node, http request URLs | `mustache` module |
| cronosjs | 1.7.1 | `sha512-d6S6+ep7dJxsAG8OQQCdKuByI/S/AV64d9OF5mtmcykOyPu92cAkAnF3Tbc9s5oOaLQBYYQmTNvjqYRkPJ/u5Q==` | inject crontab | `nodes-common` CronExpression |
| moment | 2.31.0 | `sha512-0acOTfMiWOheYS4eoWb80yYMb/JLvVv9SHbs2PehaDzfUG0Bw855SKyk0IKTnPGa5+U2bmi3W68l1+sGLX/pvw==` | typed input `date` formats | `core-runtime` MomentFormat |
| moment-timezone | 0.5.48 | `sha512-f22b8LV1gbTO2ms2j2z13MuPogNoh5UzxL3nzNAYKGraILnbGc9NEE6dyiiiLv46DGRb8A4kg8UKWLjPthxBHw==` | (same) | reference for timezone goldens |
| js-yaml | 4.3.2 | `sha512-SFNOvSJ+Dgf/9An904Yx+CgSlIPCkIpao4qo51lpee25TIRejdH3rhR4EZMGoNx3/TP3O+wzWuiTFl4sqbltzA==` | template YAML output | `nodes-function` TemplateNodeYaml (flat subset) |
| cookie | 0.7.2 | `sha512-yki5XnKuf750l50uGTllt6kKILY4nQ1eNIQatoXEByZ5dWgnKqbnqmTrBE5B4N7lrMJKQ2ytWMiTO2o0v6Ew/w==` | http request cookies | `nodes-network` CookieCodec |
| tough-cookie | 5.1.2 | `sha512-FVDYdxtnj0G6Qm/DhNPSb8Ju59ULcup3tuJxkFb5K8Bv2pUXILbf0xZWU8PX8Ov19OXljbUyveOFwRMwkXzO+A==` | http request cookie jar | `nodes-network` Cookies (matching rules), CookieDate (`parseDate`) |
| hash-sum | 2.0.0 | `sha512-WdZTbAByD+pHfl/g9QSsBIIwy8IT+EsPiKDs0KNX+zSHhdDLFKdZu0BQHljvO+0QI/BasbMSUa8wYNCZTvhslg==` | http request | `nodes-network` HashSum |
| form-data | 4.0.6 | `sha512-vKatAh4SlVfgbv+YtmhiRjhEMJsYpsG1Y2rMQtR+SVSbytsSD1YGzDIcrAJmdFec88u/+VoGmxnl+80gL1tRCQ==` | http request multipart | behaviour reference for `nodes-network` MultipartForm |
| got | 14.6.6 | `sha512-QLV1qeYSo5l13mQzWgP/y0LbMr5Plr5fJilgAIwgnwseproEbtNym8xpLsDzeZ6MWXgNE6kdWGBjdh3zT/Qerg==` | http request | behaviour reference for `nodes-network` |
| lodash.clonedeep | 4.5.0 | `sha512-H5ZhCF25riFd9uB5UCkVKo61m3S/xZk1x4wA6yp/L3RFP6Z/eHH1ymQcGLo7J3GMPfm0V/7m1tryHuGVxpqEBQ==` | `RED.util.cloneMessage` | `core-model` deepClone |
| node-red-contrib-throttle | 0.1.7 | `sha512-rMo4hV5M0OuLm0Qsm0Cr1RYq5q/DPewtV6PG2+5cLw8Hb/h+2uNXf6NHqdsANzd7gYLqiNdRsOeiWn7BuZ6+6w==` | community node `throttle` (D47) | `nodes-contrib` ThrottleNode (texts: `nodes-contrib-messages`); `throttle.html`, `icons/throttle.png` taken unchanged from the npm tarball by `nodes-contrib-editor` (`fromNpm`) |
| node-red-contrib-counter | 0.1.6 | `sha512-rgNuF7NtmCi3U/W+WU3CxcaCOEVxkZZBM+sMuZmvH7n1/cyUeVuera4si8A/J2NKl5/1kzoFoVKHvWCydwYKRg==` | community node `counter` (D47) | `nodes-contrib` CounterNode (texts: `nodes-contrib-messages`); `counter.html`, `icons/counter.png` taken unchanged from the npm tarball by `nodes-contrib-editor` (`fromNpm`) |
| JSONata (vendored in `@node-red/util/lib/jsonata.js`, no version string) | sha256 `6eeefde322f459a520c4be5e47de7d692c75847d9556b9e98aa4b2f3dc1cd2e8` | JSONata expressions | not ported (deferred) |
| mustache spec | commit `e8ec001db7f594521e773c34866aca2b5d6b0037` | — | test data in `mustache` spec tests |

### Editor libraries (shipped as editor files; from npm)

Taken unmodified from the npm tarballs at build time (`nodes-extra-editor`: `editorAssets { fromNpm(…) }`, registry as
Gradle Ivy repository, versions `npm-*` in `gradle/libs.versions.toml`, the integrity below verified before
extraction) and bundled below `resources/knotengruen-extra/`; nothing is copied into the repository except
`leaflet-geoman/THIRD-PARTY-LICENSES.txt` (assembled by us). Only the files listed are bundled (no source maps).

| Library | Version / integrity | Files | Licence |
|---|---|---|---|
| leaflet | 1.9.4 | `sha512-nxS1ynzJOmOlHp+iL3FyWqK89GtNL8U8rvlMOsQdTTssxZwCXh8N2NB3GDQOL+YR3XnWyZAxwQixURb+FA74PA==` | `dist/leaflet.js`, `dist/leaflet.css`, `dist/images/*.png`, `LICENSE` → `leaflet/` | BSD-2-Clause |
| @geoman-io/leaflet-geoman-free | 2.20.2 | `sha512-KQpSe0VKyuVCudq/08rMjJW1vvIwFldTwBny2wZ7ABcyyUAP7/eoFo967hCu9yRqAAHb4QOxC6gY5dGqttY68g==` | `dist/leaflet-geoman.min.js`, `dist/leaflet-geoman.css`, `LICENSE` → `leaflet-geoman/`; `THIRD-PARTY-LICENSES.txt` assembled from the licence files of the bundled dependencies (npm install of 2.20.2, 2026-10-19) | MIT (bundles its dependencies, see NOTICE) |
| @mapbox/geojson-rewind | 0.5.2 (algorithm only) | — | ring orientation in `nodes-extra-editor` `LocationSwitchEditor.kt` (`rewindRing`) | ISC |

## Environment used for golden files and contract recordings

| Item | Value |
|---|---|
| Node.js (reference runs: `golden.js`, admin contract recording, fixtures) | v22.16.0 |
| Node.js used by Kotlin/JS tests (Gradle-managed) | v22.0.0 (KGP 2.0.21 default) |

V8 version affects some error texts and sort behaviour; see docs/reference/compatibility.md (D26).

## Upstream → Kotlin map

| Upstream (packages/node_modules/@node-red/…) | Kotlin |
|---|---|
| `nodes/core/common/{05-junction,20-inject,21-debug,24-complete,25-catch,25-status,60-link,90-comment,91-global-config,98-unknown}.js` | `nodes-common` (`*Node.kt`, CronExpression, EncodeObject); `core-model` JsInspect (Node.js `util.inspect`) |
| `nodes/core/function/{10-switch,15-change,16-range,80-template,89-delay,89-trigger,rbe}.js` | `nodes-function` (`*Node.kt`, JsTimers); `mustache` (mustache.js port); `core-model` JsRegExp |
| `nodes/core/network/21-httprequest.js` | `nodes-network` HttpRequestNode |
| `nodes/core/sequence/{17-split,18-sort,19-batch}.js` | `nodes-sequence` (Split/Join/Sort/BatchNode) |
| `node-red-contrib-throttle/throttle.js`, `node-red-contrib-counter/counter.js` (npm packages, not @node-red) | `nodes-contrib` (Throttle/CounterNode); goldens in `conformance/cases/contrib` (`golden.js` loads the packages) |
| `runtime/lib/flows/{Flow,Subflow,Group,util,index}.js` | `core-runtime` flow/ (Flow, Subflow, FlowConfigParser, DeployDiff), KnotengruenRuntime |
| `runtime/lib/nodes/Node.js`, `runtime/lib/nodes/index.js` | `core-model` KgNode/NodeEnv, `core-runtime` NodeInstance, NodeRegistry, LinkTargetRegistry |
| `runtime/lib/nodes/context/{index,memory,localfilesystem}.js` | `core-runtime` context/ |
| `runtime/lib/storage/localfilesystem/` (flows + credentials) | `runtime-embed` storage/FileFlowStorage |
| `util/lib/util.js` | `core-model` Util*, MessageProperty, KgJson; `core-runtime` typed/, env/ |
| `editor-api/lib/` (admin HTTP API, comms) | `admin-api`, `admin-embed` (`editor-api/lib/admin/context.js` → `AdminServer.contextRoutes`) |
| `runtime/lib/api/context.js` (runtime context API behind `/context`) | `admin-embed` ContextApi; `core-runtime` context/ContextInspector |
| `nodes/locales/en-US/messages.json`, `runtime/locales/en-US/runtime.json` | `core-runtime-messages` catalogs `node-red` / `runtime`: taken from the `@node-red/nodes` / `@node-red/runtime` npm tarballs at build time (`messages { fromNpm(…) }`, `npm-node-red-core` in `gradle/libs.versions.toml`, integrity as above) and reduced to the texts the runtime can emit — those referenced by `x._("key")` calls in `nodes/core/**/*.js` (without the editor's `core/common/lib/debug/**`) and `runtime/lib/**/*.js` (D48); texts unchanged, generated into Kotlin (`knotengruen.messages`) |
| `test/nodes/core/**/*_spec.js`, `test/unit/@node-red/**/*_spec.js` | ported 1:1 into the matching module's `commonTest` (original test names kept); skipped cases are listed in the area spec's "Skipped spec cases" section (`docs/superpowers/specs/*.md`) |

## Updating to a newer Node-RED

1. In `tools/reference/node-red-src`: `git fetch --tags --depth 50 && git diff 5.0.8 <new-tag> --stat -- packages/node_modules/@node-red test` — use the map above to find affected Kotlin code.
2. Check `nodes/locales/en-US/messages.json` and editor-client changes (bump `npm-node-red-core` and the integrity values in `core-runtime-messages/build.gradle.kts`; `CatalogKeySelectionTest` tells whether a Kotlin key lost its text) (Admin API contract: rerun `node tools/reference/admin-golden.js conformance/admin` and `admin-embed/contract/record-context.js` / `record-flow-state.js` and diff the goldens/fixtures.)
3. Bump `tools/reference/package.json`, `npm install`, regenerate goldens (`node tools/reference/golden.js conformance/cases`) and review the golden diff — every changed golden is a behaviour change to port or to document.
4. Update this file, `docs/project/DECISIONS.md` (new baseline decision) and `docs/reference/compatibility.md`.
