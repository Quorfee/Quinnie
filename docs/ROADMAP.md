# Roadmap

> Rule: build only the current version. Live with it for a few weeks before starting the next.

## v0 — Rescue and foundations
- [x] Create the repo with these docs, `.gitignore` and the Gradle wrapper
- [x] Decide: refactor the earlier Antigravity prototype into this structure, or start clean
      using it only as reference (**user decision: start clean — ADR-012**)
- [x] `./gradlew assembleDebug` works from a clean checkout
- [x] Linux-only CI workflow: build + lint on PR, with `concurrency` and `paths:` filters

## v1 — The thin slice
**One forge, two agents, one loop.**

- [x] `ForgeProvider` interface + **GitHub** implementation (R8)
- [x] Profiles with keystore-held tokens (R2)
- [x] Projects with forge-populated repo picker and active project (R3)
- [x] Options-block format defined and documented for agents (`docs/OPTIONS-BLOCK.md`)
- [x] Phone app: pending decisions, PR list, diff view, review/approve (R4)
- [x] Watch app: pending decisions, A/B/C taps, voice reply, active project (R1)
- [x] Watch tile showing active project + pending decision count
- [x] Cost classification from `runs-on:` + phone confirmation for high cost (R5)
- [x] Desktop companion: local runner for **Gemini CLI** (R6)
- [ ] **Claude**: hosted CI via GitHub Action with subscription token, or local (R7)

**Success criterion:** over 2–3 weeks, the user regularly unblocks agents from the watch.
If not, stop and reassess before v2.

## v2 — Only if v1 earns it
- CI allowance on the tile (R9)
- Notification tuning, complications
- Antigravity as a local agent (if it can run non-interactively)

## Later / maybe
- Forgejo/Codeberg forge provider (R10)
- Copilot as an optional agent
- Play Store release (`.aab`), multi-user hardening
- Android home-screen widgets: work stats, current state, counts of outstanding actions/questions/PRs, tap-to-refresh, and tap-to-open app stats (`#38`, requires ADR per ADR-011)
- AI-code-friendly Android keyboard and separate Wear OS keyboard (stock-style layouts with an AI code snippet key page and AI auto-complete bar via the four-squares button or emoji slot — `#39`, requires ADR per ADR-009 & ADR-011)
- Android Auto support: strictly voice-only when the car is moving, plus full "carpark mode" when stationary/parked if permitted by Android Auto APIs (`#49`, requires ADR per ADR-009 & ADR-011)

## Explicitly out of scope (for now)
- Approving or merging from the watch
- Integrating with vendors' proprietary mobile app APIs
- macOS/Windows builds on hosted CI
- Any feature that requires GitHub Copilot
