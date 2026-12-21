# Architecture decisions (ADRs)

Status values: **Accepted** · **Proposed** · **Superseded**. Do not reverse an Accepted
decision without a new ADR that supersedes it.

---

## ADR-001 — The repository is the single source of truth
**Status:** Accepted
**Context:** The first prototype was built entirely in local files with no version control,
which made it impossible for other agents to collaborate and tied it to one machine.
**Decision:** All code, docs and agent instructions live in a git repo. One shared
`AGENTS.md`; tool-specific files only point to it.
**Consequences:** Any agent can work on the project; builds must be reproducible headless.

## ADR-002 — Native Kotlin + Compose for phone and watch
**Status:** Accepted
**Context:** Wear OS apps cannot be PWAs; Tiles and Complications need native APIs.
**Decision:** Kotlin + Jetpack Compose (Compose for Wear OS on the watch). Phone ↔ watch
via the Wearable Data Layer, so both apps share `applicationId` and signing key.
**Consequences:** Sideloaded APKs for v1; App Bundles (`.aab`) only if published to Play later.

## ADR-003 — Profiles and Projects are separate concepts
**Status:** Accepted
**Context:** The prototype had connection profiles (work, personal) but no way to say
which repo or project to act on.
**Decision:** Profile = identity + secrets. Project = profile + repo(s) + assigned agents.
All actions run in the **active project**.
**Consequences:** Projects are non-secret config, stored outside the keystore; active
project shown on every surface.

## ADR-004 — Secrets in keystore, configuration outside it
**Status:** Accepted
**Decision:** Only tokens/keys go in the keystore. Project, repo, branch and assignment
data is ordinary config.
**Consequences:** Config can sync and back up; security posture unchanged for secrets.

## ADR-005 — The forge is the hub, not vendor mobile APIs
**Status:** Accepted
**Context:** Vendor mobile apps are non-standard and proprietary. Forge APIs (issues,
PRs, comments, checks) are documented and stable, and agents can already report through them.
**Decision:** Phone, watch and desktop integrate with the forge API. Agents are driven
and report back via forge comments and PRs.
**Consequences:** Adding an agent doesn't mean integrating another proprietary API.

## ADR-006 — The forge is pluggable; GitHub is an option, not a requirement
**Status:** Accepted
**Context:** Not every user wants GitHub/Microsoft at the centre of their workflow.
**Decision:** Define a `ForgeProvider` interface. Implement **GitHub only** in v1.
**Consequences:** No GitHub-specific types leak outside the GitHub provider.

## ADR-007 — Agents run where their subscription works
**Status:** Accepted
**Context:** Users spread usage across providers. Some subscriptions work in hosted CI
(Claude subscription OAuth token); some only work signed-in locally (Google AI Pro via Gemini CLI).
**Decision:** Each agent assignment has `runsWhere: local | hosted-ci`. The desktop
companion is the **local agent runner** and the default path (forge-neutral, no CI billing).
**Consequences:** Local agents need the desktop to be on; hosted CI is optional per project.

## ADR-008 — No GitHub Copilot dependency
**Status:** Accepted
**Context:** Copilot is paywalled for individuals, BYOK is limited, and Copilot code
review consumes Actions minutes.
**Decision:** Copilot is an optional agent, never required for core functionality.

## ADR-009 — The watch never approves, merges or types
**Status:** Accepted
**Context:** Diffs can't be read on a watch; approving from it rubber-stamps AI output.
**Decision:** Watch = status, choices, voice. Review/approve/merge = phone or desktop.
**Consequences:** Can be revisited for trivial cases later via a new ADR.

## ADR-010 — Cost-aware by default
**Status:** Accepted
**Context:** Private-repo Actions minutes are a limited monthly allowance; macOS runners
cost roughly 10× Linux; agent PRs can trigger expensive CI in **target** repos.
**Decision:** Projects carry a per-workflow cost profile (read from `runs-on:`).
High-cost actions require phone confirmation. Recommend target-repo guardrails
(see `CONSTRAINTS.md`).

## ADR-011 — Small versions over big builds
**Status:** Accepted
**Context:** Explicit concern about over-engineering.
**Decision:** Interfaces for extension points; one implementation each in v1. New
components only via ADR. Live with each version before expanding.

## ADR-012 — Gradle multi-module layout, Kotlin/JVM desktop runner, and clean-start baseline
**Status:** Accepted
**Context:** `v0` requires agreeing on the Gradle module layout, choosing whether to refactor
the earlier local prototype or start clean, fixing the shared `applicationId`/signing setup
for Wearable Data Layer (ADR-002), and resolving the open question in `ARCHITECTURE.md` §6
on how the desktop companion runs. A browser-sandboxed web/PWA cannot spawn local CLI
processes (`gemini`, `claude`) or natively access OS credential stores required by ADR-007
and R6.
**Decision:**
1. **Clean start:** Treat any earlier local prototype as **reference only**; build cleanly
   from scratch inside this repository.
2. **Gradle multi-module layout** (single root build, headless `./gradlew assembleDebug`):
   - `:shared` — pure Kotlin/JVM module: forge-neutral domain models, `ForgeProvider` and
     `AgentProvider` interfaces, `companion-options` parser/serializer, and non-secret config
     schema. Zero GitHub-specific imports or types (enforces R8 at compile time).
   - `:forge-github` — pure Kotlin/JVM module depending only on `:shared`: v1
     `GitHubForgeProvider` implementation and GitHub Actions `runs-on:` workflow cost
     classifier (R5, R8).
   - `:phone` — Android app (Kotlin + Jetpack Compose) depending on `:shared` and
     `:forge-github`.
   - `:watch` — Wear OS app (Kotlin + Compose for Wear OS + Wear Tiles) depending on
     `:shared` only (talks to `:phone` via Wearable Data Layer, never calls forge directly).
   - `:desktop` — Kotlin/JVM CLI/daemon local agent runner depending on `:shared` and
     `:forge-github`, able to spawn local CLIs (`gemini`, `claude`) and access the OS
     credential store without duplicating domain or forge code.
3. **Shared `applicationId` and signing:** Both `:phone` and `:watch` use
   `applicationId = "com.quorfee.quinnie"` and a shared signing configuration (standard
   debug keystore for local/CI debug builds; release keystore path/passwords supplied via
   uncommitted `keystore.properties` or environment variables — never committed).
4. **Theme polarity:** Standard UI polarity — Light Mode uses Espresso Brown (`#3E2217`)
   foreground on Warm Cream (`#F6EFE9`) background; Dark Mode uses Warm Cream (`#F6EFE9`)
   foreground on Espresso Brown (`#3E2217`) background (OLED-friendly default on Wear OS).
**Consequences:**
- R8 forge isolation is compiler-enforced by separating `:shared` from `:forge-github`.
- `:phone`, `:watch`, and `:desktop` share one Kotlin codebase and build under one Gradle
  wrapper without introducing a second language toolchain.
- Desktop companion can optionally add a lightweight local UI in a future ADR without
  changing the daemon core.

## ADR-013 — Local Google AI Pro execution via unmodified Antigravity CLI (`agy`) with Gemini CLI (`gemini`) compatibility
**Status:** Proposed
**Context:** Research for `T1.6.1` (`#29`, Dec 20, 2026) confirmed that on June 18, 2026 Google
retired consumer personal-account ("Sign in with Google" / Google AI Pro / Google One) OAuth access
from standalone **Gemini CLI (`gemini`)** and transitioned consumer users to **Antigravity CLI
(`agy`)**. Standalone `gemini` continues to work for `GEMINI_API_KEY`, Vertex AI, and enterprise
Gemini Code Assist accounts. Furthermore, Google's revised Antigravity Additional Terms of Service
(Dec 1, 2026) and official FAQ explicitly permit invoking the unmodified `agy` CLI in headless mode
(`agy -p --output-format json`) from another harness/companion on a personal account, while
prohibiting OAuth token extraction, raw model-proxy repurposing, and multi-account pooling.
**Decision:**
1. Implement `:desktop`'s local Google agent runner (`T1.6.2`) using a configurable subprocess
   `AgentProvider` that supports **both** unmodified official CLIs via headless `-p` /
   `--output-format json`:
   - **`agy` (Antigravity CLI)** — default binary for personal Google AI Pro subscriptions (passes
     `--print-timeout` and `--sandbox`; relies on `agy`'s own cached interactive sign-in).
   - **`gemini` (Gemini CLI)** — drop-in alternative when the user configures `GEMINI_API_KEY`,
     Vertex AI, or an enterprise Code Assist license.
2. Enforce strict ToS guardrails in code (documented in [`docs/LOCAL-AGENT-CLI.md`](LOCAL-AGENT-CLI.md)):
   - Never read, copy, store, or forward Google/Antigravity OAuth tokens outside the official CLI.
   - Delegate full workspace turns to the official CLI — never use it as a raw inference proxy.
   - Single-user personal account only; bounded poll cadence and per-repo concurrency of 1.
**Consequences:**
- Google AI Pro subscribers can run local v1 Gemini/Antigravity agent turns immediately without
  paying separate API-key fees, fulfilling ADR-007 and R6.
- No extra cloud services or SDK dependencies are added; both CLIs share one clean subprocess
  adapter inside `:desktop`.
- `docs/CONSTRAINTS.md` and `docs/LOCAL-AGENT-CLI.md` capture dated external facts so future CLI
  changes are easy to re-verify.


