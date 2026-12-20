# Optional Hosted CI Agent Setup — Claude Code (R7)

Quinnie supports running **Claude** either **locally** via the Desktop companion (`runsWhere: local`,
zero CI billing) or optionally in **hosted CI** (`runsWhere: hosted-ci`) so Claude can respond
to watch/phone decisions even when your desktop is off (`ADR-007`, `R7`).

> **Important:** This guide uses your existing **Claude Pro / Max subscription OAuth token**
> (`CLAUDE_CODE_OAUTH_TOKEN`), **not** a pay-as-you-go `ANTHROPIC_API_KEY`.

---

## 1. Generate a Subscription OAuth Token (One-Time)

On a machine where Claude Code CLI is installed and signed in with your subscription:

```bash
claude setup-token
```

Copy the generated OAuth token. **Never commit it to any repository.**

## 2. Add the Repository Secret in Your Target Repo

In the target GitHub repository you want Claude to work on:

1. Open **Settings → Secrets and variables → Actions → New repository secret**.
2. Set **Name** to `CLAUDE_CODE_OAUTH_TOKEN`.
3. Paste the OAuth token from step 1 and save.

## 3. Install the Linux-Only Workflow Template

Copy [`docs/templates/claude-hosted-ci.yml`](templates/claude-hosted-ci.yml) into your target
repository at:

```text
.github/workflows/claude-companion.yml
```

What the template enforces by default (`docs/CONSTRAINTS.md`, `ADR-010`):
- Runs on **`ubuntu-latest` only** (never macOS or Windows hosted runners).
- Uses **`concurrency` with `cancel-in-progress: true`** per issue/PR thread so rapid follow-ups
  do not pile up duplicate runs.
- Enforces **`timeout-minutes: 15`** and restricts triggers to `OWNER`, `MEMBER`, or
  `COLLABORATOR` comments mentioning `@claude`.

### Target-Repo Guardrails for Expensive Jobs

If your target repository also has macOS, Windows, or larger-runner release workflows, gate them
so agent PRs cannot burn monthly private-repo Actions minutes:

```yaml
on:
  workflow_dispatch:
  push:
    tags: ['v*']
  pull_request:
    types: [labeled]          # run only when an explicit label (e.g. build:mac) is added
    paths-ignore: ['**.md', 'docs/**']

concurrency:
  group: ${{ github.workflow }}-${{ github.ref }}
  cancel-in-progress: true
```

## 4. Teach Target-Repo Agents `companion-options`

Paste [`docs/templates/target-repo-AGENTS-snippet.md`](templates/target-repo-AGENTS-snippet.md)
into your target repository's `AGENTS.md` (see full schema in [`docs/OPTIONS-BLOCK.md`](OPTIONS-BLOCK.md)).

## 5. Configure `runsWhere` in Quinnie

In your Quinnie project configuration (`Project.agentAssignments`):

| Mode | Setting | Behaviour |
|---|---|---|
| **Hosted CI** *(works when desktop is off)* | `agent: claude`, `runsWhere: hosted-ci` | Phone/Watch replies post `@claude ...` to the forge; GitHub Actions runs Claude; Desktop local runner ignores Claude mentions for this project. |
| **Local** *(default — zero CI minutes)* | `agent: claude`, `runsWhere: local` | Desktop companion picks up `@claude` requests and runs Claude locally; no GitHub Action needed. |
