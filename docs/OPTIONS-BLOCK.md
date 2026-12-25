# `companion-options` Comment Protocol (v1)

This document defines the forge-neutral comment format used by AI coding agents to request
glanceable human decisions on an issue or pull request, and the reply format Quinnie posts
back when the user taps an option or replies by voice (`R1`, `ARCHITECTURE.md` §5.1 & §6).

## 1. Agent Request Block

When an agent needs a short human decision, it posts a comment on the relevant issue or PR
containing a fenced JSON code block with the info string **`companion-options`**:

````markdown
I hit a branching point on caching — how would you like to proceed?

```companion-options
{
  "version": 1,
  "decisionId": "dec-2026-12-19-01",
  "agent": "claude",
  "prompt": "Which caching strategy should we implement?",
  "allowVoice": true,
  "options": [
    { "key": "A", "label": "In-memory LRU", "description": "Fastest; resets on restart" },
    { "key": "B", "label": "Disk ETag cache", "description": "Survives restarts; saves rate limit" },
    { "key": "C", "label": "Skip caching" }
  ]
}
```
````

### Field Reference

| Field | Type | Required | Rules |
|---|---|---|---|
| `version` | integer | Yes | Must be `1` for this spec. Unknown future fields are ignored. |
| `decisionId` | string | Yes | Non-blank identifier unique within the issue/PR thread (e.g. `dec-2026-12-19-01`). Two threads may use the same id; Quinnie tells them apart by thread. |
| `agent` | string | Yes | One of `claude`, `gemini`, `copilot`, `antigravity`. |
| `prompt` | string | Yes | Short, glanceable question suitable for a watch screen. |
| `allowVoice` | boolean | No | Defaults to `true`. Controls whether watch voice reply is offered alongside taps. |
| `options` | array | Yes | At least 1 option; keep to 2–4 short choices (e.g. `A`, `B`, `C`) for wrist readability. |
| `options[].key` | string | Yes | Non-blank, unique within the block (case-insensitive, e.g. `A`, `B`, `C`). |
| `options[].label` | string | Yes | Short tap label displayed on the watch chip. |
| `options[].description` | string | No | Optional extra context shown on the phone. |

### Parser Resilience Rules
- Prose markdown outside the ` ```companion-options ` fence is ignored by the parser.
- Malformed JSON, unsupported versions, blank prompts, empty option lists, or duplicate option
  keys are ignored safely without failing the poll loop.
- Other fenced code blocks (e.g. ` ```kotlin `, ` ```json `) are ignored.

## 2. Reply Format

When the user responds from the watch or phone, Quinnie posts a reply comment on the same
issue/PR containing a human-readable `@<agent>` mention plus an invisible HTML metadata marker
for deterministic idempotency:

### Option Selection Reply
```markdown
@claude choose B
<!-- companion-reply: {"version":1,"decisionId":"dec-2026-12-19-01","kind":"option","optionKey":"B"} -->
```

### Voice Transcript Reply
```markdown
@claude Go with B and add unit tests for 304 responses
<!-- companion-reply: {"version":1,"decisionId":"dec-2026-12-19-01","kind":"voice"} -->
```

## 3. Answered-State Detection (Idempotency)

When scanning an issue or PR's comments chronologically, a `companion-options` decision is
considered **answered** (and excluded from pending decisions) if any **later** comment on the
same thread matches either:

1. **Structured reply marker:** a `<!-- companion-reply: {...} -->` marker with matching
   `decisionId`, **or**
2. **Plain human fallback:** a comment posted after the options block matching
   `@<agent> choose <key>` (case-insensitive) where `<key>` is one of that decision's option keys.

This prevents duplicate wrist notifications when multiple decisions occur in the same thread or
when the user replies manually on the forge web UI.
