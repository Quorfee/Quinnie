# Local Agent CLI Invocation & Terms of Service Compliance

> **Verified:** December 20, 2026 (Task `T1.6.1` / `#29`, see [ADR-013](DECISIONS.md#adr-013--local-google-ai-pro-execution-via-unmodified-antigravity-cli-agy-with-gemini-cli-gemini-compatibility) and [`CONSTRAINTS.md`](CONSTRAINTS.md)).

This document specifies how the `:desktop` companion invokes local AI coding CLIs non-interactively while remaining strictly compliant with vendor Terms of Service.

---

## 1. Platform transition affecting Google AI Pro (June 18, 2026)

On **June 18, 2026**, Google retired personal/consumer Google Account OAuth sign-in ("Sign in with Google" for Free, Google AI Pro, and Google AI Ultra) from standalone **Gemini CLI (`gemini`)** and transitioned consumer users to **Antigravity CLI (`agy`)**:

- Official banner on [`geminicli.com/docs/cli/headless/`](https://geminicli.com/docs/cli/headless/) and [`geminicli.com/docs/get-started/authentication/`](https://geminicli.com/docs/get-started/authentication/):
  > *"Unpaid tier and Google One users: Gemini CLI was replaced by Antigravity CLI on June 18th, 2026. To learn more, visit Antigravity."*
- **Impact on Quinnie:**
  - **Personal Google AI Pro / Google AI Ultra subscribers** must run the official **`agy` (Antigravity CLI)** binary locally to use their subscription quota.
  - **API-key (`GEMINI_API_KEY`), Vertex AI, and enterprise Gemini Code Assist** users can continue using the official **`gemini` (Gemini CLI)** binary.
  - `:desktop` supports **both** unmodified CLI backends behind `AgentProvider`, defaulting consumer Google AI Pro sessions to `agy` while keeping `gemini` configurable.

---

## 2. Verified Non-Interactive (Headless) Invocation Flags

### 2.1 Antigravity CLI (`agy`) — Google AI Pro / Google One default

Source: [Headless mode — Antigravity CLI](https://antigravity.google/docs/cli/headless/)

#### Single-turn JSON command
```bash
agy -p "<prompt>" --output-format json --print-timeout 15m --sandbox
```

| Flag | Purpose |
|---|---|
| `-p`, `--print`, `--prompt` | Run one prompt non-interactively and exit (stdout = response, stderr = diagnostics). |
| `--output-format json` | Emit a single JSON envelope on stdout upon completion. |
| `--output-format stream-json` | Emit newline-delimited JSON (`init`, `step_update`, `result`) for live progress monitoring. |
| `--print-timeout 15m` | Hard wall-clock ceiling (default `0s` = unlimited; Quinnie sets a bounded timeout). |
| `--sandbox` | Enable OS terminal sandbox containment where supported. |
| `--model <slug>` / `--effort <lvl>` | Optional model/effort pin (fails loudly on unknown slugs rather than silently falling back). |
| `--conversation <id>` / `-c` | Resume an existing conversation ID across turns. |

#### JSON output envelope (`--output-format json`)
```json
{
  "conversation_id": "055a398f-db14-4c5f-abbb-1bf03f8120a7",
  "status": "SUCCESS",
  "response": "...agent reply text (may contain companion-options block)...",
  "error": null,
  "duration_seconds": 7.16,
  "num_turns": 1,
  "usage": {
    "input_tokens": 10415,
    "output_tokens": 657,
    "thinking_tokens": 616,
    "cache_read_tokens": 8113,
    "total_tokens": 11072
  }
}
```

- **Terminal `status` values:** `SUCCESS`, `ERROR`, `CANCELED`, `INTERRUPTED`, `INVALID`, `WAITING`, `RUNNING`.
- **Exit codes:** `0` = success; non-zero (`1`, `2`) = failure (diagnostics on `stderr`, error details in JSON `error` field).
- **Authentication:** Reuses locally cached interactive login (run `agy` interactively once). If unauthenticated in a non-TTY headless process, `agy` exits immediately with an auth error instead of hanging.
- **Permissions in headless mode:** Respects `~/.gemini/antigravity-cli/settings.json` (`permissions.allow` rules) and `auto` mode where available (v1.5.7+); unapproved risky actions are soft-denied cleanly without hanging. Do **not** pass `--dangerously-skip-permissions` by default.

---

### 2.2 Gemini CLI (`gemini`) — API Key / Vertex AI / Enterprise Code Assist

Source: [Headless mode reference — Gemini CLI](https://geminicli.com/docs/cli/headless/) and [Automate tasks with headless mode](https://geminicli.com/docs/cli/tutorials/automation/)

#### Single-turn JSON command
```bash
gemini -p "<prompt>" --output-format json
```

| Flag | Purpose |
|---|---|
| `-p`, `--prompt` | Trigger non-interactive headless mode (stdout = response). |
| `--output-format json` | Emit a single JSON object `{ "response", "stats", "error" }`. |
| `--output-format stream-json` | Emit JSONL events (`init`, `message`, `tool_use`, `tool_result`, `error`, `result`). |
| `--approval-mode=auto_edit` | Auto-approve safe edit tools without interactive prompts (prefer over `--yolo` unless sandboxed). |
| `--yolo` / `--approval-mode=yolo` | Auto-approve all tool calls (enables Docker sandbox by default; opt-in only). |

- **Exit codes:** `0` = success; `1` = general/API failure; `42` = invalid input/arguments; `53` = turn limit exceeded.
- **Authentication:** Uses cached enterprise/Code Assist credentials, `GEMINI_API_KEY`, or Vertex AI (`GOOGLE_CLOUD_PROJECT` + ADC/service account). Consumer Google AI Pro OAuth is no longer accepted on standalone `gemini`.

---

## 3. Google Terms of Service Findings (Checked Dec 20, 2026)

Sources:
- [Google Antigravity FAQ](https://antigravity.google/docs/faq/)
- [Google Antigravity Additional Terms of Service](https://antigravity.google/terms/) (revised Dec 1, 2026)

### Explicitly permitted
Per the official Antigravity FAQ (*"Can I use Antigravity CLI headless mode from another harness or share accounts?"* and *"Can I use third-party software with my Antigravity account?"*):
- Running the **unmodified official `agy` CLI in headless mode (`agy -p`)** — including invoking it as a tool or subagent from another harness or companion daemon — **is permitted** under Google's Terms of Service.
- Wrapping the unmodified official runtime through supported interfaces (headless CLI, Agent Client Protocol `agy acp`, MCP servers, skills, hooks, rules) is permitted.

### Explicitly prohibited (enforced as hard Quinnie guardrails)
1. **No OAuth token extraction or reuse:** Quinnie must **never** read, copy, store, forward, or pass Google/Antigravity OAuth credentials outside the official CLI runtime. `:desktop` only spawns the unmodified CLI executable and relies on the CLI's own cached local sign-in.
2. **No raw model-proxy repurposing:** Quinnie must **never** wrap `agy` as a raw LLM inference backend for an external agent loop. `:desktop` delegates a full coding/decision turn in the repository workspace directly to the official CLI.
3. **No account sharing, pooling, or reselling:** Quinnie is personal-first and single-user; each local desktop daemon runs strictly under the user's own personal account.
4. **No automated account switching / quota pooling:** Never rotate multiple personal Google accounts to bypass plan rate limits.

### Account scope note (Dec 1, 2026 ToS revision)
Google revised the Antigravity Additional Terms of Service on December 1, 2026 to state explicitly that violations may suspend **Antigravity access only** (with an appeal path) and have **no impact on the user's broader Google account**.

---

## 4. Implementation Rules for `:desktop` (`T1.6.2`)

1. Execute unmodified `agy` (default for `AgentKind.GEMINI` / `AgentKind.ANTIGRAVITY` on personal Google AI Pro) or `gemini` (when configured for API key / Vertex AI / enterprise) via `ProcessBuilder` with `workingDirectory = localRepoCheckout`.
2. Pass `-p <prompt> --output-format json` (plus `--print-timeout` and `--sandbox` for `agy`) with stdin closed so the process can never hang waiting for interactive TTY input.
3. Parse `response`, `status`, and `error` from stdout JSON; fall back cleanly to raw stdout/stderr diagnostics if non-JSON output occurs on crash.
4. Enforce a polite poll interval and single-concurrency execution per repo checkout to avoid hitting burst RPM/TPM limits (`429 Resource Exhausted`).
5. Never touch `~/.gemini/` or OS Google OAuth caches from Quinnie code.
