# Architecture

## 1. Overview

```mermaid
flowchart LR
  subgraph Wrist["Wear OS (Pixel Watch)"]
    W[Watch app<br/>status · A/B/C · voice]
    T[Tile / Complication<br/>active project · allowance]
  end

  subgraph Phone["Android (Pixel)"]
    P[Phone app<br/>profiles · projects · review/approve]
  end

  subgraph Desktop["Desktop companion"]
    D[Local agent runner<br/>polls forge · runs local agents]
    LA[Local agents<br/>Gemini CLI · Antigravity · Claude Code]
  end

  subgraph Forge["Source control forge (GitHub in v1)"]
    F[(Issues · PRs · comments · checks)]
    CI[Hosted CI<br/>optional per project]
  end

  W <-- Wearable Data Layer --> P
  T --- W
  P <-- Forge API --> F
  D <-- Forge API --> F
  D --> LA
  LA -- PRs / comments --> F
  F -- triggers --> CI
  CI -- e.g. @claude action --> F
```

**Key idea:** the phone, watch and desktop never talk to AI vendors' proprietary mobile
APIs. Work state lives in the **forge**; agents run **where their subscription works**
(locally on the desktop, or in hosted CI) and report back through the forge.

## 2. Components

| Component | Responsibility | Not responsible for |
|---|---|---|
| **Watch app** (Kotlin, Compose for Wear OS) | Notifications, status, *what's next?*, A/B/C choices, voice replies, active-project display | Typing, reading diffs, approving/merging PRs, expensive actions |
| **Tile / Complication** | Glanceable active project, pending decisions, CI allowance used | Interaction beyond opening the app |
| **Phone app** (Kotlin, Compose) | Profiles, projects, forge API calls, reading PRs/diffs, review/approve, cost confirmations, syncing state to the watch | Running agents |
| **Desktop companion** | Local agent runner: polls the forge for agent requests, runs agents with locally signed-in subscriptions, posts results back; project config management | Being the hub that the watch depends on when away from home |
| **Forge** (GitHub in v1) | Shared work state: issues, PRs, comments, reviews, checks | — (external) |
| **Hosted CI** (optional, per project) | Running agents that support subscription auth in CI (e.g. Claude Code GitHub Action) | macOS/Windows builds by default |

## 3. Data model

```mermaid
erDiagram
  PROFILE ||--o{ PROJECT : "used by"
  PROFILE ||--o{ CREDENTIAL : holds
  PROJECT ||--|{ REPO : targets
  PROJECT ||--o{ AGENT_ASSIGNMENT : uses
  PROJECT ||--o{ ACTIVITY : has
  REPO ||--o{ WORKFLOW_COST : "has CI cost profile"

  PROFILE {
    string id
    string name "e.g. work, personal"
  }
  CREDENTIAL {
    string profileId
    string kind "forge token | agent token"
    string keystoreRef "secret lives in keystore only"
  }
  PROJECT {
    string id
    string name
    string profileId
    bool active
  }
  REPO {
    string forge "github (v1)"
    string owner
    string name
    string defaultBranch
  }
  AGENT_ASSIGNMENT {
    string agent "claude | gemini | copilot | antigravity"
    string runsWhere "local | hosted-ci"
  }
  WORKFLOW_COST {
    string workflow
    string runnerOs "linux | macos | windows"
    string costClass "low | high"
  }
  ACTIVITY {
    string kind "next | choice | pr | review | approve"
    string state
  }
```

### Storage rules
- **Secrets** (tokens) → platform keystore only. Referenced by `keystoreRef`.
- **Everything else** (profiles' names, projects, repos, assignments, cost profiles)
  → ordinary app config, so it can sync phone ↔ watch ↔ desktop and be backed up.
- Profiles define **who you are**; projects define **what you're working on**.
  A profile's token scope should limit which repos can be added to its projects.

## 4. Extension points (interfaces now, implementations later)

```kotlin
interface ForgeProvider {          // v1: GitHubForgeProvider only
    suspend fun listRepos(): List<RepoRef>
    suspend fun listIssues(repo: RepoRef): List<Issue>
    suspend fun listPullRequests(repo: RepoRef): List<PullRequest>
    suspend fun comment(target: CommentTarget, body: String)
    suspend fun checks(pr: PullRequest): List<CheckRun>
    suspend fun review(pr: PullRequest, verdict: ReviewVerdict, body: String?)
    suspend fun workflowCostProfile(repo: RepoRef): List<WorkflowCost>
}

interface AgentProvider {          // v1: Claude (hosted CI or local), Gemini (local)
    val id: String
    val runsWhere: RunLocation     // LOCAL | HOSTED_CI
    suspend fun request(project: Project, instruction: AgentInstruction)
}
```

Likely future forge: Forgejo/Codeberg (Forgejo Actions is broadly compatible with
GitHub Actions syntax). **Do not implement until the roadmap says so.**

## 5. Core flows

### 5.1 The decision loop

```mermaid
sequenceDiagram
  participant A as Agent (local or CI)
  participant F as Forge
  participant P as Phone
  participant W as Watch

  A->>F: Posts comment with options A/B/C (structured block)
  P->>F: Polls / receives notification
  P->>W: Sync pending decision (Data Layer)
  W->>W: User taps B (or replies by voice)
  W->>P: Choice B
  P->>F: Reply comment "@agent choose B"
  F->>A: Picks up reply, continues
  A->>F: Opens PR
  P->>W: "PR ready for review" (watch: view only)
  Note over P: Review / approve on phone only
```

### 5.2 Cost-gated actions
1. Before an action that triggers CI, the phone checks the project's `WORKFLOW_COST`.
2. `high` cost (macOS/Windows/larger runners) → **confirmation on the phone**, never a
   single tap on the watch.
3. The tile shows CI allowance used this month (endpoint to be confirmed — see open questions).

### 5.3 Where agents run
| Agent | v1 location | Why |
|---|---|---|
| Claude | Hosted CI (Claude Code GitHub Action with subscription OAuth token) **or** local | Subscription auth is supported in CI |
| Gemini | **Local** (desktop companion, Gemini CLI signed in with Google account) | Consumer subscription credits are documented for local sign-in only, not headless CI |
| Copilot | Optional, not in v1 | Paywall; consumes Actions minutes for code review |
| Antigravity | Local, if it can be driven non-interactively (open question) | Machine-local tool |

## 6. Open questions
- ~~How exactly does the desktop companion trigger Gemini CLI / Antigravity non-interactively,
  and do Google's terms permit unattended use of a consumer subscription?~~ **Resolved (Dec 2026):**
  See [`docs/LOCAL-AGENT-CLI.md`](LOCAL-AGENT-CLI.md), [`docs/CONSTRAINTS.md`](CONSTRAINTS.md),
  and **ADR-013** (unmodified `agy -p --output-format json` for Google AI Pro + `gemini -p --output-format json`
  for API key / enterprise; ToS explicitly permits headless subprocess invocation without OAuth token reuse).
- Which forge API endpoint gives a personal account's Actions usage for the allowance tile? *(Deferred to v2 — R9.)*
- ~~Structured format for agent "A/B/C" options in comments.~~ **Resolved:** Specified in
  [`docs/OPTIONS-BLOCK.md`](OPTIONS-BLOCK.md) (`companion-options` fenced JSON block).
- ~~Does the desktop companion need to be native, or can it stay web/PWA?~~ **Resolved:**
  Kotlin/JVM CLI/daemon in `:desktop` (**ADR-012**).
