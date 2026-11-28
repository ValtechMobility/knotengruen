## What and why

## Checklist
- [ ] Tests written first (failing test, then the change); Node-RED spec cases ported 1:1 where they exist
- [ ] Module gate run: `./gradlew :<module>:check :<module>:koverVerify` (full gate: see [CONTRIBUTING.md](../CONTRIBUTING.md#gate))
- [ ] [docs/reference/compatibility.md](../docs/reference/compatibility.md) updated for new unsupported features or divergences
- [ ] [docs/reference/features.md](../docs/reference/features.md) updated for user-visible changes
- [ ] Commit messages follow `<type>(KNOTENGRUEN-<n>): <imperative summary>` (or `<type>: <summary>` without a plan)

Contributions are licensed under Apache-2.0 as stated in Section 5 of the [licence](../LICENSE).
