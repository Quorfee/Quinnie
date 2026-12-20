<!-- Copy this section into a target repository's AGENTS.md so AI agents
     work cleanly with Quinnie's watch/phone decision loop and CI cost guardrails. -->

## Quinnie Companion Integration

### Requesting a human decision (`companion-options` v1)
When you hit a genuine branching point (e.g., architecture choice, trade-off, or next step),
post a forge comment containing a fenced `companion-options` JSON block with 2–4 short options
so the user can unblock you with a single tap on their watch:

````markdown
```companion-options
{
  "version": 1,
  "decisionId": "dec-YYYY-MM-DD-01",
  "agent": "claude",
  "prompt": "Short, glanceable question (<= 80 chars)?",
  "allowVoice": true,
  "options": [
    { "key": "A", "label": "Short tap label", "description": "Optional extra detail for phone" },
    { "key": "B", "label": "Second option" },
    { "key": "C", "label": "Third option" }
  ]
}
```
````

Rules:
- Keep `prompt` and `options[].label` concise enough to read at a glance on a Pixel Watch.
- Use a unique `decisionId` per question within the same issue or PR thread.
- Set `"agent"` to your handle (`"claude"`, `"gemini"`, `"copilot"`, or `"antigravity"`).
- When the user replies `@<agent> choose <key>` (or sends a voice reply), treat that as the
  authoritative decision and continue without re-asking the same `decisionId`.
- Open a pull request when ready — never expect approval or merge from the watch (review and
  approval happen on phone or desktop only).

### CI cost guardrails
- **Linux runners only** (`ubuntu-latest`) for PR checks.
- **Never add macOS or Windows hosted runners** to workflows unless explicitly requested by the user.
- Gate expensive or release workflows behind `workflow_dispatch`, tags (`v*`), or explicit PR
  labels (`types: [labeled]`), and always include `concurrency` with `cancel-in-progress: true`
  and `paths:` / `paths-ignore:` filters.
