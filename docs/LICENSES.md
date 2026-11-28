# Licence inventory

Every third-party source in the published artifacts and in this repository, with its licence and the evidence it was
taken from. It records facts; it is not legal advice.

Sections 1–5 are maintained by hand (each row names the file the licence was read from); section 6 is generated from
the Gradle dependency graph and the npm package trees by `./gradlew licenceInventory` (`licenceInventoryCheck` fails
when it is out of date — run it after changing `gradle/libs.versions.toml`, a published module's dependencies or the
npm package dependencies).

Abbreviations — *artifacts*: Maven jars/AARs/klibs (+ metadata and sources jars) of the published library modules
(all `knotengruen.kmp-library` modules except `testkit`, `conformance-tests`) and the npm package `knotengruen-runtime`
(the `knotengruen-admin` package is not part of the repository for now). *Tarball*: the package's npm registry tarball (`package/…`), verified by its sha512 integrity
(docs/reference/upstream.md).

## 1. Knotengruen itself

| Item | Licence | Where | Evidence |
|---|---|---|---|
| All Knotengruen code, docs and artifacts | Apache-2.0 (D22, D40) | every artifact | `LICENSE`; POM `<licenses>` (`knotengruen.kmp-library`); npm `"license": "Apache-2.0"` |
| `NOTICE` (attributions), `THIRD-PARTY-LICENSES` (full texts of the ported MIT/ISC/BSD code) | — | every artifact: `META-INF/io.github.valtechmobility.knotengruen/<module>/` in jars, AAR `classes.jar`, klibs, metadata and sources jars; package root of both npm tarballs | `legalFilesCheck` (R-BUILD-32, in `check`) |
| Third-party licence texts of bundled editor files | see §3 | `META-INF/io.github.valtechmobility.knotengruen/<module>/third-party/` of `nodes-extra-editor`, `nodes-contrib-editor` | `legalFilesCheck` |

## 2. Ported or derived code (no third-party files shipped; code rewritten in Kotlin)

| Work | Version | SPDX | Module(s) → artifacts | How used | Evidence |
|---|---|---|---|---|---|
| Node-RED (runtime, core nodes, util, registry/editor-api behaviour, tests) | 5.0.8 | Apache-2.0 | all runtime modules, `admin-api`, `admin-embed`; tests repo only | ported code and tests (1:1 spec ports) | `tools/reference/node_modules/{node-red,@node-red/runtime,@node-red/util,@node-red/nodes,@node-red/registry,@node-red/editor-api}/LICENSE` + `package.json` `license`; upstream repo `LICENSE` at tag 5.0.8 (no NOTICE file upstream) |
| Node-RED en-US message catalogs (`messages.json`, `runtime.json`, runtime subset) | 5.0.8 | Apache-2.0 | `core-runtime-messages` → artifacts | texts copied unchanged at build time from the tarballs (`messages { fromNpm }`) | `@node-red/nodes` / `@node-red/runtime` tarballs `package/LICENSE` |
| mustache.js | 4.2.0 | MIT | `mustache` → artifacts | template engine port | `tools/reference/node_modules/mustache/LICENSE` |
| cronosjs | 1.7.1 | ISC | `nodes-common` | cron expression port | `tools/reference/node_modules/cronosjs/LICENSE` |
| moment | 2.31.0 | MIT | `core-runtime` | date format token port | `tools/reference/node_modules/moment/LICENSE` |
| js-yaml | 4.3.2 | MIT | `nodes-function` | YAML output subset (behaviour) | `tools/reference/node_modules/js-yaml/LICENSE` |
| lodash.clonedeep | 4.5.0 | MIT | `core-model` | `cloneMessage` behaviour | `tools/reference/node_modules/lodash.clonedeep/LICENSE` |
| cookie | 0.7.2 | MIT | `nodes-network` | parse/serialize port | `tools/reference/node_modules/cookie/LICENSE` |
| tough-cookie | 5.1.2 | BSD-3-Clause | `nodes-network` | cookie matching rules | `tools/reference/node_modules/tough-cookie/LICENSE` |
| hash-sum | 2.0.0 | MIT | `nodes-network` | hash port | `tools/reference/node_modules/hash-sum/license` |
| Node.js `util.inspect` | (v22 behaviour) | MIT | `core-model` (JsInspect) | subset port for debug output | Node.js v22.16.0 distribution `LICENSE` (Node.js part) |
| @mapbox/geojson-rewind | 0.5.2 | ISC | `nodes-extra-editor` | ring orientation algorithm (`rewindRing`) | tarball `package/LICENSE.txt`, `package.json` `license: ISC` |
| node-red-contrib-throttle | 0.1.7 | Apache-2.0 | `nodes-contrib` | node behaviour port (D47) | tarball `package/LICENSE`, `package.json` `license` |
| node-red-contrib-counter | 0.1.6 | Apache-2.0 | `nodes-contrib` | node behaviour port (D47) | tarball `package/LICENSE`, `package.json` `license` |
| form-data, got | 4.0.6, 14.6.6 | MIT | — | behaviour reference only (no code ported) | `tools/reference/node_modules/{form-data/License,got/license}` |
| moment-timezone | 0.5.48 | MIT | — | reference for timezone goldens only | `tools/reference/node_modules/moment-timezone/LICENSE` |
| JSONata (vendored in `@node-red/util`) | — | MIT | — | not ported (deferred) | — |

The full licence texts of the MIT/ISC/BSD works above are in `THIRD-PARTY-LICENSES` (shipped in every artifact).

## 3. Third-party files bundled unchanged (editor modules, admin npm package)

| Package | Version | SPDX | Files | Where | Evidence |
|---|---|---|---|---|---|
| leaflet | 1.9.4 | BSD-2-Clause | `dist/leaflet.js`, `dist/leaflet.css`, `dist/images/*.png` | `nodes-extra-editor` → artifacts (served to the browser by the admin) | tarball `package/LICENSE` (shipped as `leaflet/LICENSE.txt` + `third-party/`), `package.json` `license` |
| @geoman-io/leaflet-geoman-free | 2.20.2 | MIT | `dist/leaflet-geoman.min.js`, `dist/leaflet-geoman.css` | as Leaflet | tarball `package/LICENSE` (shipped as `leaflet-geoman/LICENSE.txt`) |
| — bundled inside `leaflet-geoman.min.js` | see right | MIT: lodash 4.18.1, Turf.js 7.4.0 (15 modules), polyclip-ts 0.16.8, bignumber.js 9.3.1, rbush 3.0.1, point-in-polygon-hao 1.2.4; ISC: quickselect 2.0.0 (inside `rbush.min.js`), tinyqueue 2.0.3; BSD-3-Clause: splaytree-ts 1.0.2; Unlicense: robust-predicates 2.0.4 + 3.0.3; 0BSD: tslib 2.8.1 (listed as a precaution) | — | as Leaflet | `leaflet-geoman/THIRD-PARTY-LICENSES.txt` (in the repo); checked against the 2.20.2 tarball's `dist/leaflet-geoman.min.js.map` (`sources`) and the licence files of an npm install of 2.20.2 |
| node-red-contrib-throttle | 0.1.7 | Apache-2.0 | `throttle.html`, `icons/throttle.png`, `LICENSE` | `nodes-contrib-editor` → artifacts | tarball `package/LICENSE` (copyright Daniel 'Eisbehr' Kern) |
| node-red-contrib-counter | 0.1.6 | Apache-2.0 | `counter.html`, `icons/counter.png`, `LICENSE` | as throttle | tarball `package/LICENSE` |

The Kotlin/JS output of the Maven dependencies (Kotlin stdlib, kotlinx, Ktor, KotlinCrypto) is compiled into both npm
packages; they are listed in §6.

## 4. Used at runtime but not distributed by Knotengruen

| Package | Version | SPDX | How | Evidence |
|---|---|---|---|---|
| @node-red/editor-client | 5.0.8 | Apache-2.0 (bundles its own third-party browser libraries) | Android/JVM hosts provide it as files (`AssetSource`) | `tools/reference/node_modules/@node-red/editor-client/LICENSE` |
| @node-red/nodes | 5.0.8 | Apache-2.0 | provided to the admin as files (editor HTML, locales, icons) | `tools/reference/node_modules/@node-red/nodes/LICENSE` |
| OpenStreetMap tiles | — | data ODbL; tile use under the OSMF tile usage policy | loaded by the browser from `tile.openstreetmap.org` when the location_switch editor shows its map (default; configurable, R-EXTRA-18) | [OSMF tile usage policy](https://operations.osmfoundation.org/policies/tiles/) |

Their transitive npm dependencies are in §6.

## 5. Repository only (not in any artifact)

| Item | Licence / terms | Evidence |
|---|---|---|
| Corpus: Node-RED example flows (`conformance/corpus/nodered-examples`, 40 flows) | Apache-2.0 | `@node-red/nodes` 5.0.8 `package/LICENSE`; `conformance/corpus/SOURCES.md` §1 |
| Corpus: flows.nodered.org flows (`conformance/corpus/flows-library`, 8 flows) and the cases derived from them (`conformance/cases/corpus/flows-library`, 8 with goldens) | OpenJS Foundation Terms of Use (code: OpenJS IP Policy → Apache-2.0; other content: CC-BY-4.0); no per-flow licence | `conformance/corpus/SOURCES.md` §2 (per-flow author + URL); D40 |
| Golden files (`conformance/**/*.golden.json`) | generated by the reference Node-RED 5.0.8 from our cases | `tools/reference/golden.js` |
| mustache spec test data (ported into `mustache` tests) | MIT | github.com/mustache/spec at commit `e8ec001db7f594521e773c34866aca2b5d6b0037` (`LICENSE`) |
| `tools/reference` (only `package.json` / `package-lock.json` committed; `node_modules` and `node-red-src` gitignored) | each package's own licence (`package-lock.json` records the `license` field of every package) | `tools/reference/package-lock.json` |
| Test-only libraries (kotlin-test, kotlinx-coroutines-test, kotest, Turbine, JUnit 5, Truth, MockK, Cucumber; mocha via Kotlin/JS) | Apache-2.0 / EPL-2.0 / MIT (not shipped) | `gradle/libs.versions.toml`, `kotlin-js-store/yarn.lock` |
| Build tools (Gradle, Kotlin Gradle plugin, AGP, Kover, ktlint, detekt, Gradle Nexus Publish Plugin) | Apache-2.0 (not shipped) | `gradle/libs.versions.toml` |

## 6. Dependencies (generated)

<!-- generated by ./gradlew licenceInventory: start -->

### Maven dependencies of the published modules

Runtime classpaths (`jvmRuntimeClasspath`, android runtime classpath, `jsRuntimeClasspath`) of the 21 published library modules; licence as declared in the component's POM (or its parent POM; several POM licences are joined with OR, although a POM does not say whether they apply alternatively or together). The Maven/AAR artifacts declare these as dependencies; the npm packages bundle the Kotlin/JS output of the `js` ones.

Totals: Apache-2.0 77, MIT 1

| Component | Version | Licence (SPDX) | POM licence | Targets | Used by |
|---|---|---|---|---|---|
| `com.squareup.okhttp3:okhttp` | 4.12.0 | Apache-2.0 | The Apache Software License, Version 2.0 | android, jvm | nodes-network |
| `com.squareup.okio:okio-jvm` | 3.6.0 | Apache-2.0 | The Apache Software License, Version 2.0 | android, jvm | nodes-network |
| `com.squareup.okio:okio` | 3.6.0 | Apache-2.0 | The Apache Software License, Version 2.0 | android, jvm | nodes-network |
| `com.typesafe:config` | 1.4.2 | Apache-2.0 | Apache-2.0 | android, jvm | admin-api, admin-embed |
| `io.ktor:ktor-events-jvm` | 2.1.3 | Apache-2.0 | The Apache Software License, Version 2.0 | android, jvm | admin-api, admin-embed |
| `io.ktor:ktor-events` | 2.1.3 | Apache-2.0 | The Apache Software License, Version 2.0 | android, jvm | admin-api, admin-embed |
| `io.ktor:ktor-http-cio-jvm` | 2.1.3 | Apache-2.0 | The Apache Software License, Version 2.0 | android, jvm | admin-api, admin-embed |
| `io.ktor:ktor-http-cio` | 2.1.3 | Apache-2.0 | The Apache Software License, Version 2.0 | android, jvm | admin-api, admin-embed |
| `io.ktor:ktor-http-jvm` | 2.1.3 | Apache-2.0 | The Apache Software License, Version 2.0 | android, jvm | admin-api, admin-embed |
| `io.ktor:ktor-http` | 2.1.3 | Apache-2.0 | The Apache Software License, Version 2.0 | android, jvm | admin-api, admin-embed |
| `io.ktor:ktor-io-jvm` | 2.1.3 | Apache-2.0 | The Apache Software License, Version 2.0 | android, jvm | admin-api, admin-embed |
| `io.ktor:ktor-io` | 2.1.3 | Apache-2.0 | The Apache Software License, Version 2.0 | android, jvm | admin-api, admin-embed |
| `io.ktor:ktor-network-jvm` | 2.1.3 | Apache-2.0 | The Apache Software License, Version 2.0 | android, jvm | admin-api, admin-embed |
| `io.ktor:ktor-network` | 2.1.3 | Apache-2.0 | The Apache Software License, Version 2.0 | android, jvm | admin-api, admin-embed |
| `io.ktor:ktor-serialization-jvm` | 2.1.3 | Apache-2.0 | The Apache Software License, Version 2.0 | android, jvm | admin-api, admin-embed |
| `io.ktor:ktor-serialization` | 2.1.3 | Apache-2.0 | The Apache Software License, Version 2.0 | android, jvm | admin-api, admin-embed |
| `io.ktor:ktor-server-cio-jvm` | 2.1.3 | Apache-2.0 | The Apache Software License, Version 2.0 | android, jvm | admin-api, admin-embed |
| `io.ktor:ktor-server-cio` | 2.1.3 | Apache-2.0 | The Apache Software License, Version 2.0 | android, jvm | admin-api, admin-embed |
| `io.ktor:ktor-server-core-jvm` | 2.1.3 | Apache-2.0 | The Apache Software License, Version 2.0 | android, jvm | admin-api, admin-embed |
| `io.ktor:ktor-server-core` | 2.1.3 | Apache-2.0 | The Apache Software License, Version 2.0 | android, jvm | admin-api, admin-embed |
| `io.ktor:ktor-server-host-common-jvm` | 2.1.3 | Apache-2.0 | The Apache Software License, Version 2.0 | android, jvm | admin-api, admin-embed |
| `io.ktor:ktor-server-host-common` | 2.1.3 | Apache-2.0 | The Apache Software License, Version 2.0 | android, jvm | admin-api, admin-embed |
| `io.ktor:ktor-server-websockets-jvm` | 2.1.3 | Apache-2.0 | The Apache Software License, Version 2.0 | android, jvm | admin-api, admin-embed |
| `io.ktor:ktor-server-websockets` | 2.1.3 | Apache-2.0 | The Apache Software License, Version 2.0 | android, jvm | admin-api, admin-embed |
| `io.ktor:ktor-utils-jvm` | 2.1.3 | Apache-2.0 | The Apache Software License, Version 2.0 | android, jvm | admin-api, admin-embed |
| `io.ktor:ktor-utils` | 2.1.3 | Apache-2.0 | The Apache Software License, Version 2.0 | android, jvm | admin-api, admin-embed |
| `io.ktor:ktor-websocket-serialization-jvm` | 2.1.3 | Apache-2.0 | The Apache Software License, Version 2.0 | android, jvm | admin-api, admin-embed |
| `io.ktor:ktor-websocket-serialization` | 2.1.3 | Apache-2.0 | The Apache Software License, Version 2.0 | android, jvm | admin-api, admin-embed |
| `io.ktor:ktor-websockets-jvm` | 2.1.3 | Apache-2.0 | The Apache Software License, Version 2.0 | android, jvm | admin-api, admin-embed |
| `io.ktor:ktor-websockets` | 2.1.3 | Apache-2.0 | The Apache Software License, Version 2.0 | android, jvm | admin-api, admin-embed |
| `org.fusesource.jansi:jansi` | 2.4.0 | Apache-2.0 | The Apache Software License, Version 2.0 | android, jvm | admin-api, admin-embed |
| `org.jetbrains.kotlin:kotlin-dom-api-compat` | 2.0.21 | Apache-2.0 | The Apache License, Version 2.0 | js | core-model, core-runtime, core-runtime-messages, mustache, nodes-common, nodes-contrib, nodes-contrib-editor, nodes-contrib-messages, nodes-extra, nodes-extra-editor, nodes-extra-messages, nodes-function, nodes-host, nodes-host-editor, nodes-host-messages, nodes-network, nodes-sequence, runtime-embed, runtime-embed-testing |
| `org.jetbrains.kotlin:kotlin-reflect` | 1.7.20 | Apache-2.0 | The Apache License, Version 2.0 | android, jvm | admin-api, admin-embed |
| `org.jetbrains.kotlin:kotlin-stdlib-jdk7` | 1.8.0 | Apache-2.0 | The Apache License, Version 2.0 | android, jvm | admin-api, admin-embed |
| `org.jetbrains.kotlin:kotlin-stdlib-jdk7` | 1.8.20 | Apache-2.0 | The Apache License, Version 2.0 | android, jvm | core-model, core-runtime, core-runtime-messages, mustache, nodes-common, nodes-contrib, nodes-contrib-editor, nodes-contrib-messages, nodes-extra, nodes-extra-editor, nodes-extra-messages, nodes-function, nodes-host, nodes-host-editor, nodes-host-messages, nodes-sequence, runtime-embed, runtime-embed-testing |
| `org.jetbrains.kotlin:kotlin-stdlib-jdk7` | 1.9.10 | Apache-2.0 | The Apache License, Version 2.0 | android, jvm | nodes-network |
| `org.jetbrains.kotlin:kotlin-stdlib-jdk8` | 1.8.0 | Apache-2.0 | The Apache License, Version 2.0 | android, jvm | admin-api, admin-embed |
| `org.jetbrains.kotlin:kotlin-stdlib-jdk8` | 1.8.20 | Apache-2.0 | The Apache License, Version 2.0 | android, jvm | core-model, core-runtime, core-runtime-messages, mustache, nodes-common, nodes-contrib, nodes-contrib-editor, nodes-contrib-messages, nodes-extra, nodes-extra-editor, nodes-extra-messages, nodes-function, nodes-host, nodes-host-editor, nodes-host-messages, nodes-sequence, runtime-embed, runtime-embed-testing |
| `org.jetbrains.kotlin:kotlin-stdlib-jdk8` | 1.9.10 | Apache-2.0 | The Apache License, Version 2.0 | android, jvm | nodes-network |
| `org.jetbrains.kotlin:kotlin-stdlib-js` | 2.0.21 | Apache-2.0 | The Apache License, Version 2.0 | js | core-model, core-runtime, core-runtime-messages, mustache, nodes-common, nodes-contrib, nodes-contrib-editor, nodes-contrib-messages, nodes-extra, nodes-extra-editor, nodes-extra-messages, nodes-function, nodes-host, nodes-host-editor, nodes-host-messages, nodes-network, nodes-sequence, runtime-embed, runtime-embed-testing |
| `org.jetbrains.kotlin:kotlin-stdlib` | 2.0.21 | Apache-2.0 | The Apache License, Version 2.0 | android, js, jvm | all |
| `org.jetbrains.kotlin:kotlinx-atomicfu-runtime` | 1.8.20 | Apache-2.0 | The Apache License, Version 2.0 | js | core-model, core-runtime, core-runtime-messages, mustache, nodes-common, nodes-contrib, nodes-contrib-editor, nodes-contrib-messages, nodes-extra, nodes-extra-editor, nodes-extra-messages, nodes-function, nodes-host, nodes-host-editor, nodes-host-messages, nodes-network, nodes-sequence, runtime-embed, runtime-embed-testing |
| `org.jetbrains.kotlinx:atomicfu-js` | 0.21.0 | Apache-2.0 | The Apache Software License, Version 2.0 | js | core-model, core-runtime, core-runtime-messages, mustache, nodes-common, nodes-contrib, nodes-contrib-editor, nodes-contrib-messages, nodes-extra, nodes-extra-editor, nodes-extra-messages, nodes-function, nodes-host, nodes-host-editor, nodes-host-messages, nodes-network, nodes-sequence, runtime-embed, runtime-embed-testing |
| `org.jetbrains.kotlinx:kotlinx-coroutines-bom` | 1.7.3 | Apache-2.0 | The Apache Software License, Version 2.0 | android, jvm | all |
| `org.jetbrains.kotlinx:kotlinx-coroutines-core-js` | 1.7.3 | Apache-2.0 | The Apache Software License, Version 2.0 | js | core-model, core-runtime, core-runtime-messages, mustache, nodes-common, nodes-contrib, nodes-contrib-editor, nodes-contrib-messages, nodes-extra, nodes-extra-editor, nodes-extra-messages, nodes-function, nodes-host, nodes-host-editor, nodes-host-messages, nodes-network, nodes-sequence, runtime-embed, runtime-embed-testing |
| `org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm` | 1.7.3 | Apache-2.0 | The Apache Software License, Version 2.0 | android, jvm | all |
| `org.jetbrains.kotlinx:kotlinx-coroutines-core` | 1.7.3 | Apache-2.0 | The Apache Software License, Version 2.0 | android, js, jvm | all |
| `org.jetbrains.kotlinx:kotlinx-coroutines-jdk8` | 1.7.3 | Apache-2.0 | The Apache Software License, Version 2.0 | android, jvm | admin-api, admin-embed |
| `org.jetbrains.kotlinx:kotlinx-coroutines-test-js` | 1.7.3 | Apache-2.0 | The Apache Software License, Version 2.0 | js | runtime-embed-testing |
| `org.jetbrains.kotlinx:kotlinx-coroutines-test-jvm` | 1.7.3 | Apache-2.0 | The Apache Software License, Version 2.0 | android, jvm | runtime-embed-testing |
| `org.jetbrains.kotlinx:kotlinx-coroutines-test` | 1.7.3 | Apache-2.0 | The Apache Software License, Version 2.0 | android, js, jvm | runtime-embed-testing |
| `org.jetbrains.kotlinx:kotlinx-io-bytestring-js` | 0.3.5 | Apache-2.0 | The Apache Software License, Version 2.0 | js | core-runtime, nodes-host, nodes-host-editor, runtime-embed, runtime-embed-testing |
| `org.jetbrains.kotlinx:kotlinx-io-bytestring-jvm` | 0.3.5 | Apache-2.0 | The Apache Software License, Version 2.0 | android, jvm | admin-api, admin-embed, core-runtime, nodes-host, nodes-host-editor, runtime-embed, runtime-embed-testing |
| `org.jetbrains.kotlinx:kotlinx-io-bytestring` | 0.3.5 | Apache-2.0 | The Apache Software License, Version 2.0 | android, js, jvm | admin-api, admin-embed, core-runtime, nodes-host, nodes-host-editor, runtime-embed, runtime-embed-testing |
| `org.jetbrains.kotlinx:kotlinx-io-core-js` | 0.3.5 | Apache-2.0 | The Apache Software License, Version 2.0 | js | core-runtime, nodes-host, nodes-host-editor, runtime-embed, runtime-embed-testing |
| `org.jetbrains.kotlinx:kotlinx-io-core-jvm` | 0.3.5 | Apache-2.0 | The Apache Software License, Version 2.0 | android, jvm | admin-api, admin-embed, core-runtime, nodes-host, nodes-host-editor, runtime-embed, runtime-embed-testing |
| `org.jetbrains.kotlinx:kotlinx-io-core` | 0.3.5 | Apache-2.0 | The Apache Software License, Version 2.0 | android, js, jvm | admin-api, admin-embed, core-runtime, nodes-host, nodes-host-editor, runtime-embed, runtime-embed-testing |
| `org.jetbrains.kotlinx:kotlinx-serialization-bom` | 1.7.3 | Apache-2.0 | The Apache Software License, Version 2.0 | android, jvm | all |
| `org.jetbrains.kotlinx:kotlinx-serialization-core-js` | 1.7.3 | Apache-2.0 | The Apache Software License, Version 2.0 | js | core-model, core-runtime, core-runtime-messages, mustache, nodes-common, nodes-contrib, nodes-contrib-editor, nodes-contrib-messages, nodes-extra, nodes-extra-editor, nodes-extra-messages, nodes-function, nodes-host, nodes-host-editor, nodes-host-messages, nodes-network, nodes-sequence, runtime-embed, runtime-embed-testing |
| `org.jetbrains.kotlinx:kotlinx-serialization-core-jvm` | 1.7.3 | Apache-2.0 | The Apache Software License, Version 2.0 | android, jvm | all |
| `org.jetbrains.kotlinx:kotlinx-serialization-core` | 1.7.3 | Apache-2.0 | The Apache Software License, Version 2.0 | android, js, jvm | all |
| `org.jetbrains.kotlinx:kotlinx-serialization-json-js` | 1.7.3 | Apache-2.0 | The Apache Software License, Version 2.0 | js | core-model, core-runtime, core-runtime-messages, mustache, nodes-common, nodes-contrib, nodes-contrib-editor, nodes-contrib-messages, nodes-extra, nodes-extra-editor, nodes-extra-messages, nodes-function, nodes-host, nodes-host-editor, nodes-host-messages, nodes-network, nodes-sequence, runtime-embed, runtime-embed-testing |
| `org.jetbrains.kotlinx:kotlinx-serialization-json-jvm` | 1.7.3 | Apache-2.0 | The Apache Software License, Version 2.0 | android, jvm | all |
| `org.jetbrains.kotlinx:kotlinx-serialization-json` | 1.7.3 | Apache-2.0 | The Apache Software License, Version 2.0 | android, js, jvm | all |
| `org.jetbrains:annotations` | 23.0.0 | Apache-2.0 | The Apache Software License, Version 2.0 | android, jvm | all |
| `org.kotlincrypto.core:common-js` | 0.5.1 | Apache-2.0 | The Apache Software License, Version 2.0 | js | nodes-host, nodes-host-editor, nodes-network, runtime-embed, runtime-embed-testing |
| `org.kotlincrypto.core:common-jvm` | 0.5.1 | Apache-2.0 | The Apache Software License, Version 2.0 | android, jvm | admin-embed, nodes-host, nodes-host-editor, nodes-network, runtime-embed, runtime-embed-testing |
| `org.kotlincrypto.core:common` | 0.5.1 | Apache-2.0 | The Apache Software License, Version 2.0 | android, js, jvm | admin-embed, nodes-host, nodes-host-editor, nodes-network, runtime-embed, runtime-embed-testing |
| `org.kotlincrypto.core:digest-js` | 0.5.1 | Apache-2.0 | The Apache Software License, Version 2.0 | js | nodes-host, nodes-host-editor, nodes-network, runtime-embed, runtime-embed-testing |
| `org.kotlincrypto.core:digest-jvm` | 0.5.1 | Apache-2.0 | The Apache Software License, Version 2.0 | android, jvm | admin-embed, nodes-host, nodes-host-editor, nodes-network, runtime-embed, runtime-embed-testing |
| `org.kotlincrypto.core:digest` | 0.5.1 | Apache-2.0 | The Apache Software License, Version 2.0 | android, js, jvm | admin-embed, nodes-host, nodes-host-editor, nodes-network, runtime-embed, runtime-embed-testing |
| `org.kotlincrypto.hash:md-js` | 0.5.1 | Apache-2.0 | The Apache Software License, Version 2.0 | js | nodes-network |
| `org.kotlincrypto.hash:md-jvm` | 0.5.1 | Apache-2.0 | The Apache Software License, Version 2.0 | android, jvm | nodes-network |
| `org.kotlincrypto.hash:md` | 0.5.1 | Apache-2.0 | The Apache Software License, Version 2.0 | android, js, jvm | nodes-network |
| `org.kotlincrypto.hash:sha2-js` | 0.5.1 | Apache-2.0 | The Apache Software License, Version 2.0 | js | nodes-host, nodes-host-editor, nodes-network, runtime-embed, runtime-embed-testing |
| `org.kotlincrypto.hash:sha2-jvm` | 0.5.1 | Apache-2.0 | The Apache Software License, Version 2.0 | android, jvm | admin-embed, nodes-host, nodes-host-editor, nodes-network, runtime-embed, runtime-embed-testing |
| `org.kotlincrypto.hash:sha2` | 0.5.1 | Apache-2.0 | The Apache Software License, Version 2.0 | android, js, jvm | admin-embed, nodes-host, nodes-host-editor, nodes-network, runtime-embed, runtime-embed-testing |
| `org.slf4j:slf4j-api` | 1.7.36 | MIT | MIT License | android, jvm | admin-api, admin-embed |

### npm dependencies of the npm package

Declared in the `package.json` of the assembled package and installed by npm next to it (not bundled); transitive dependencies and `license` fields from the Kotlin/JS install (`build/js/node_modules`, versions as in `kotlin-js-store/yarn.lock`).

Totals: 

| Package | Version | Licence (`license` field) | Installed with |
|---|---|---|---|
<!-- generated by ./gradlew licenceInventory: end -->
