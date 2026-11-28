# Conformance cases

Each `*.case.json` describes a flow plus input steps; `*.golden.json` holds the messages the
reference Node-RED 5.0.8 runtime produced for it. The Kotlin testkit runs the same case against the
KMP runtime and compares (`_msgid` ignored).

Regenerate goldens (requires `npm ci` in `tools/reference`):

    node tools/reference/golden.js conformance/cases            # all
    node tools/reference/golden.js conformance/cases/function   # subtree

Case format: see the header of `tools/reference/golden.js`. Capture outputs by wiring to nodes of type `helper`.
Order independent asynchronous outputs (e.g. several `http request`s) with `{"awaitCount": n}` steps (wait until n
messages were captured), not with `waitMs` gaps: a wall-clock gap does not hold under load.
Golden files are committed; review diffs when regenerating.

## Admin API cases (`admin/`)

`admin/<area>/*.case.json` drive the Admin API (HTTP requests, `/comms` subscriptions, userDir files) against the
reference Node-RED and Knotengruen's admin from the same userDir content and settings; `*.golden.json` hold the
reference's answers. Format: header of `tools/reference/admin-golden.js`. Replayed by `AdminConformanceTest`
(conformance-tests, jvm/android host/node).

    node tools/reference/admin-golden.js conformance/admin            # all (starts Node-RED per case)
    node tools/reference/admin-golden.js --dump /tmp/x conformance/admin/editor/load.case.json

Only `admin/normalisation.json` decides what is not compared; every rule has a reason (unported node sets, volatile
ids, documented COMPATIBILITY rows, …), and a rule that changes nothing in any case fails the test (stale). A
documented divergence is a step's `divergence` (reason = COMPATIBILITY row; `compare` narrows the fields) or
`knotengruen` (the documented answer). Credentials in cases are fake test values.
