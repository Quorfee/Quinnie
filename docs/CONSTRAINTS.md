# Constraints and external facts

> Facts about third-party platforms **change**. Each entry is dated. Re-verify before
> relying on one for a design decision.

## Platform facts

| Fact | Implication | Checked |
|---|---|---|
| Wear OS apps must be native; Tiles/Complications are native APIs | No PWA on the watch | Dec 2026 |
| Wearable Data Layer needs the same `applicationId` and signing key on phone and watch | Keep one signing key; never lose the keystore | Dec 2026 |
| Play Store requires App Bundles (`.aab`) | APKs fine for sideloading in v1 | Dec 2026 |

## AI agent authentication

| Agent | Subscription auth in hosted CI? | Notes | Checked |
|---|---|---|---|
| Claude (Claude Code GitHub Action) | **Yes** — `CLAUDE_CODE_OAUTH_TOKEN` from `claude setup-token` (Pro/Max/Team/Enterprise) | Token is tied to the subscription of whoever generated it | Dec 2026 |
| Gemini (run-gemini-cli Action) | **No documented route** — CI uses `GEMINI_API_KEY` or Workload Identity Federation | Google AI Pro/Ultra sign-in is documented for **local** Gemini CLI use → run locally | Dec 2026 |
| Copilot | Requires Copilot plan; limited BYOK | Copilot code review consumes Actions minutes on private repos | Dec 2026 |

**To verify:** whether Google's terms allow unattended/automated local use of a consumer subscription.

## GitHub Actions cost (personal accounts)

| Fact | Checked |
|---|---|
| Standard hosted runners are free and unlimited on **public** repos | Dec 2026 |
| **Private** repos get a monthly included-compute allowance (reported as $12 Free / $18 Pro) | Dec 2026 (secondary source) |
| Self-hosted runners currently free per GitHub docs; a per-minute charge was announced then postponed — **may return** | Dec 2026 |
| macOS hosted runners cost roughly **10×** Linux per minute | Long-standing; re-check current rates |

## Guardrails for target repos the companion drives

Put these in each target repo's workflows and its `AGENTS.md`:

```yaml
# Expensive jobs (macOS/Windows/larger runners): never on every PR
on:
  workflow_dispatch:
  push:
    tags: ['v*']
  pull_request:
    types: [labeled]          # run only when e.g. 'build:mac' label is added
    paths-ignore: ['**.md', 'docs/**']

concurrency:
  group: ${{ github.workflow }}-${{ github.ref }}
  cancel-in-progress: true
```

- Prefer a **self-hosted runner** on the user's own Mac for macOS builds, if available.
- Agents must not add macOS/Windows hosted runners to workflows without an explicit request.
