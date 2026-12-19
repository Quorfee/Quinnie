# Vision

## The problem

People who work with several AI coding agents (GitHub Copilot, Claude, Gemini, Antigravity)
get a reasonable single pane of glass on the desktop (VS Code), but:

- **Android is scattered** — each vendor has its own app, with its own non-standard,
  often proprietary integration.
- **Wear OS is virtually empty** — yet the watch is the one screen that is always with
  you when the desktop is in another room.
- Agents **sit idle** waiting for short human decisions ("A, B or C?", "open the PR?")
  that could be made in seconds from a wrist.

## Who it's for

**Non-corporate, individual developers** — the user is the first target user. These people:

- **Spread usage across providers** because each has a paywall and limits; generous
  allowances often come with consumer subscriptions (e.g. Google AI Pro) that offer
  **no API key (BYOK)**.
- Cannot assume enterprise tooling such as GitHub Copilot Enterprise or large CI budgets.
- **Don't necessarily want GitHub/Microsoft as the keystone** of everything they do.

## The idea

A companion stack that:

1. Puts the **agent decision loop** on the watch: status, *what's next?*, A/B/C choices.
2. Uses the **phone** for anything needing reading (diffs, reviews, approvals).
3. Uses a **desktop companion** as the bridge to agents that only work with a local,
   signed-in subscription, and as the local agent runner.
4. Uses a **source control forge** (GitHub first, others optional) as the shared,
   standard meeting point for work state: issues, PRs, comments, checks.

## Principles

| Principle | Meaning |
|---|---|
| Personal-first | Built for one real user first; sideloaded APKs; generalise later |
| Bring your own subscriptions | Use what the user already pays for; never require Copilot or a specific vendor |
| Forge-neutral | GitHub is an option, not an enforced pattern |
| Cost-aware | Never surprise the user with CI or AI costs |
| Glanceable | The watch shows and chooses; it does not type or approve |
| Small versions | Ambitious architecture, minimal implementations per version |
| Repo is the truth | No state hidden in local files or agent workspaces |

## Success looks like

The user regularly reaches for the watch to unblock an agent, instead of waiting until
they're back at a desk — and nothing expensive or wrong happens because of a tap.
