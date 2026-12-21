# ADR drafts (proposals only — nothing here is accepted or implemented)

Per AGENTS.md and ADR-011, none of these is built until v1 has been lived with for 2–3 weeks and
the item is promoted into `docs/DECISIONS.md` as **Accepted**. Numbers are provisional.

## Draft A — v2: CI allowance on the tile (R9)
**Status:** Proposed
**Context:** ADR-010 makes the stack cost-aware; the tile shows project and pending count only.
**Proposal:** Show remaining hosted-CI minutes on the watch tile. Source: GitHub billing/usage
endpoints via `ForgeProvider` (a new optional capability, so non-GitHub forges can return "unknown").
**Open questions:** Which token scope exposes usage for personal vs org accounts? Refresh cadence vs
battery? Where to render without crowding the A/B/C decision count?
**Consequences:** Small `ForgeProvider` extension; read-only; no new components.

## Draft B — v2: Notification tuning and complications
**Status:** Proposed
**Context:** v1 notifications are unfiltered; the success criterion is regular unblocking from the watch.
**Proposal:** Per-project mute, quiet hours, and de-duplication of repeated decisions; a watch-face
complication with pending count. Decide based on real v1 usage data (which notifications were ignored).
**Open questions:** Where to store settings (non-secret config, ADR-004)? Is a complication distinct
enough from the tile to justify maintenance?
**Consequences:** Watch UI stays taps/voice only (ADR-009); no approve/merge on the watch.

## Draft C — v2: Antigravity as a local agent
**Status:** Proposed
**Context:** ADR-013 already runs `agy` headless for the Google provider; v2 lists "Antigravity as a
local agent". Clarify whether this is a distinct provider or the same one.
**Proposal:** Treat it as a configuration of the existing `LocalGeminiAgentProvider` subprocess
runner (binary = `agy`) rather than a new provider, unless `agy` needs different lifecycle handling.
**Open questions:** Session/resume semantics; sandbox flags; ToS constraints (no token extraction,
no multi-account pooling) must stay enforced.
**Consequences:** Likely zero new components; mostly docs and tests.

---
# "Later" items (all require an ADR first per ADR-009 / ADR-011)

## Draft D — Android home-screen widgets (#38)
**Status:** Proposed
**Proposal:** Jetpack Glance widgets on the phone: outstanding decisions/PRs count, current state,
tap-to-refresh, tap-to-open into the matching screen. Reads the same cached state as the phone app.
**Open questions:** Update cadence (WorkManager vs push); widget sizes; stale-state indication.
**Cost:** One new phone module surface; no new services.

## Draft E — AI-code-friendly keyboard, phone and Wear OS (#39)
**Status:** Proposed — **conflicts with ADR-009** on the watch.
**Context:** ADR-009 says the watch never types. A Wear keyboard needs an explicit amendment.
**Proposal:** Phone first: an IME with a code-snippet key page and an AI autocomplete bar. Wear OS
keyboard only if ADR-009 is amended (e.g. limited to the dictation/snippet fallback).
**Open questions:** Privacy of typed text sent to a model; IME is a large maintenance surface; which
model/provider powers autocomplete and at what cost (ADR-010).
**Recommendation:** Defer; highest maintenance cost on the list.

## Draft F — Android Auto, voice-only while moving (#49)
**Status:** Proposed — **conflicts with ADR-009 spirit** (approvals) if parked mode allowed them.
**Proposal:** Voice-only decision replies (A/B/C) while moving; a "carpark mode" with richer UI only
if the Android Auto Car App Library category permits it.
**Open questions:** Which Car App category fits a messaging/productivity use; Play review
requirements (we sideload today); driver-distraction rules. Approve/merge stays phone/desktop only.
**Recommendation:** Research the category rules before any code.
