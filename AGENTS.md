# AGENTS.md — shared instructions for every AI agent

> This is the **single source of truth** for AI agents working in this repo
> (Antigravity, Claude, GitHub Copilot, Gemini). `CLAUDE.md`, `GEMINI.md` and
> `.github/copilot-instructions.md` only point here. Change rules **here**, nowhere else.

## 1. What this project is

**AI Companion Stack** (working name — final name not yet decided).

A personal-first companion stack that puts the user's AI coding agents on a single
pane of glass across **Wear OS (Pixel Watch)**, **Android (Pixel phone)** and a
**desktop companion**. The core loop is short, glanceable decisions:

> agent finishes → *what's next?* → choose **A / B / C** → PR → review → approve → *what's next?*

Read in this order before doing anything:

1. [`docs/VISION.md`](docs/VISION.md) — why it exists and who it's for
2. [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) — components, data model, flows
3. [`docs/DECISIONS.md`](docs/DECISIONS.md) — agreed decisions (ADRs); do not silently reverse
4. [`docs/REQUIREMENTS.md`](docs/REQUIREMENTS.md) — user stories and acceptance tests
5. [`docs/ROADMAP.md`](docs/ROADMAP.md) — what is in v1 and what is deliberately **not**
6. [`docs/CONSTRAINTS.md`](docs/CONSTRAINTS.md) — platform, cost and pricing facts (dated)

## 2. Working rules (all agents)

### Source control
- **This repo is the source of truth.** Never keep project state only in local
  files, agent memory, chat history or tool-specific workspaces.
- Work on a **branch per agent/task** (`agent/<agent-name>/<short-task>`); merge via PR.
- Never commit secrets: keystores (`*.jks`, `*.keystore`), `local.properties`,
  signing passwords, API keys, OAuth tokens. See `.gitignore`.
- Small, reviewable PRs. One concern per PR.

### Scope discipline (anti-over-engineering)
- Build **only what [`docs/ROADMAP.md`](docs/ROADMAP.md) puts in the current version.**
- **Interfaces are cheap; implementations cost maintenance.** Define extension
  points (e.g. `ForgeProvider`, `AgentProvider`) but implement only the v1 providers.
- Do not add components, services or apps that are not in the architecture.
  If you think one is needed, **propose it in a PR description or an ADR draft** — don't build it.
- If a requirement is ambiguous, **name the gap** in the PR rather than inventing details.

### Builds and CI cost
- The project must build **headless** with the Gradle wrapper: `./gradlew assembleDebug`.
  No step may depend on a specific IDE or agent environment.
- CI uses **Linux runners only.** Never add macOS or Windows hosted runners.
- Release/packaging builds are **manual** (`workflow_dispatch`) or tag-triggered,
  never on every push or PR.
- Use `concurrency` with `cancel-in-progress: true` and `paths:` filters on workflows.

### Security
- Secrets live in the platform keystore (Android Keystore / OS credential store).
- **Non-secret configuration is not stored in the keystore** (project lists, repo
  names, branches, agent assignments). Keep secret and non-secret storage separate.
- Least privilege: prefer fine-grained, repo-scoped tokens per profile.

### Platform rules
- Android and Wear OS: **Kotlin + Jetpack Compose** (Compose for Wear OS on the watch).
- Phone and watch apps share the same `applicationId` and signing key
  (required for the Wearable Data Layer).
- The watch app does **taps and voice only — never free-text typing.**
- The watch **never approves or merges a PR**. Review/approve is phone-or-desktop only (v1).

## 3. Definition of done for any PR
- [ ] Builds with `./gradlew assembleDebug` from a clean checkout
- [ ] No secrets or machine-specific paths committed
- [ ] Matches an item in the current roadmap version
- [ ] Docs updated if behaviour, architecture or decisions changed
- [ ] New decisions recorded in `docs/DECISIONS.md`
