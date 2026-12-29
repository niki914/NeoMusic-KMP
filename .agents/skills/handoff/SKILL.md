---
name: handoff
description: Compact the current conversation into a handoff document for a fresh agent to pick up and continue the work.
---

Create a handoff document in the current workspace so a fresh agent can resume the task with zero lost context.

## Steps

1. **Load `skill:prompting` first** and follow its standards for writing agent-consumed documents (clarity, co-location, single source of truth, credential scrubbing).
2. **Scope to arguments**: If the user passed arguments, treat them as the next session's focus and tailor the handoff accordingly.
3. **Write the handoff file** in the current workspace with these sections:
   - **User messages (verbatim)**: Copy every user message 100% verbatim—exact wording, formatting, and typos—rather than summarizing or paraphrasing.
   - **Current state & next steps**: What is done, what remains, key decisions/blockers, and the immediate next action.
   - **References**: Link existing artifacts (specs, plans, ADRs, issues, commits, diffs, files) by path or URL so their content lives in one place.
   - **Suggested skills**: List the skills the next agent should invoke.
4. **Verify before finishing**: Confirm the file is saved in the current workspace, every user message is verbatim, all secrets (API keys, tokens, passwords, PII) are redacted, and report the abs handoff file path to the user.
