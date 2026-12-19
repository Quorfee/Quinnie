# Kickoff prompt for Antigravity

Paste the prompt below into Antigravity with this repo open as the workspace.

---

> This repository is the single source of truth for the project. Before writing any code,
> read `AGENTS.md`, then every file it lists in `docs/`, in order.
>
> Then do **only v0** from `docs/ROADMAP.md`:
>
> 1. Summarise your understanding of the vision, architecture and accepted decisions in
>    under 15 bullet points, and list anything ambiguous or contradictory.
> 2. Propose the Gradle module layout (phone app, watch app, shared module, desktop
>    companion location) that fits `docs/ARCHITECTURE.md`. Wait for my approval.
> 3. After approval: set up the Gradle wrapper, modules and a Linux-only CI workflow,
>    on a branch, and open it as a PR-ready change. Confirm `./gradlew assembleDebug`
>    works from a clean checkout.
>
> Rules: follow `AGENTS.md` exactly. Do not start v1 features. Do not add components that
> aren't in the architecture — propose them as ADR drafts instead. Do not reverse any
> Accepted decision in `docs/DECISIONS.md`. Never commit secrets.
>
> An earlier prototype exists in local files. Treat it as **reference only** unless I tell
> you to migrate specific parts.
