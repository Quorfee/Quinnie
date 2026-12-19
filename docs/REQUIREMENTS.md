# Requirements

Format: user story → details → acceptance tests (static checks an agent or reviewer can verify).
Tags: **[v1]** in first version · **[later]** deferred (see ROADMAP).

---

## R1 — Glanceable decision loop on the watch **[v1]**
**As a** developer away from my desk **I would like** to see when an agent needs a decision
and choose A, B or C from my watch **so that** agents don't sit idle until I'm back.

- Options come from a structured block in an agent's forge comment.
- Voice reply is allowed; free-text typing is not.

**Acceptance tests**
- [ ] A comment containing a valid options block appears on the watch as a pending decision.
- [ ] Tapping an option posts a reply comment on the correct issue/PR in the active project.
- [ ] No text-input field exists anywhere in the watch app.

## R2 — Profiles **[v1]**
**As a** user with separate accounts **I would like** connection profiles (e.g. work, personal)
**so that** credentials never cross between contexts.

**Acceptance tests**
- [ ] Each profile's tokens are stored only in the keystore.
- [ ] A project can only use repos reachable with its profile's token.

## R3 — Projects **[v1]**
**As a** user **I would like** to choose which project and repo(s) the app works on
**so that** actions never land in the wrong repo.

**Acceptance tests**
- [ ] The repo picker is populated from the forge API using the profile's token.
- [ ] Every forge action uses the active project; no action runs with no active project.
- [ ] The active project is visible on phone, watch and tile.
- [ ] Project config is not stored in the keystore.

## R4 — Review and approve on phone only **[v1]**
**As a** user **I would like** reviews and approvals restricted to the phone/desktop
**so that** I never approve AI code I haven't read.

**Acceptance tests**
- [ ] The watch app has no approve/merge action.
- [ ] The phone shows the diff before approve is enabled.

## R5 — Cost-aware actions **[v1]**
**As a** user on a limited CI allowance **I would like** warnings before expensive CI runs
**so that** a tap doesn't burn my monthly minutes.

**Acceptance tests**
- [ ] The app reads `runs-on:` from a target repo's workflows and classifies cost.
- [ ] Actions that will trigger macOS/Windows/larger runners require phone confirmation.
- [ ] The confirmation names the runner type.

## R6 — Local agent runner **[v1]**
**As a** user whose subscriptions only work locally (e.g. Google AI Pro) **I would like**
the desktop companion to run those agents and post results to the forge **so that** I can
use the credits I already pay for.

**Acceptance tests**
- [ ] The desktop companion detects agent requests on the forge for its assigned agents.
- [ ] Results are posted back as comments or PRs on the correct repo.
- [ ] Works with no hosted CI configured.

## R7 — Hosted CI agent (optional per project) **[v1, Claude only]**
**As a** user **I would like** to optionally run Claude in hosted CI with my subscription
**so that** it works when my desktop is off.

**Acceptance tests**
- [ ] Documented setup uses the subscription OAuth token, not a pay-as-you-go API key.
- [ ] The project setting `runsWhere` controls whether hosted CI or local is used.

## R8 — Forge-neutral design **[v1 interface, later implementations]**
**As a** user who may not want GitHub **I would like** the forge to be swappable
**so that** I'm not locked into one provider.

**Acceptance tests**
- [ ] All forge access goes through `ForgeProvider`.
- [ ] No GitHub-specific types outside the GitHub provider module.

## R9 — CI allowance tile **[later]**
**As a** user **I would like** to see my CI allowance used this month on the watch
**so that** I notice before it runs out.
- Open question: which API endpoint supports this for personal accounts.

## R10 — Additional forges and agents **[later]**
Forgejo/Codeberg provider; Copilot and Antigravity as agents — only when needed.

---

## Assumptions
- One user, Pixel phone and Pixel Watch, sideloaded APKs.
- The desktop is on when local agents are needed.
- Agents can be instructed (via `AGENTS.md` in target repos) to emit the options block format.

## Open questions
See [`ARCHITECTURE.md` §6](ARCHITECTURE.md#6-open-questions).
