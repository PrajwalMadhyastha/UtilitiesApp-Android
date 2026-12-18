---
name: bug
description: Investigate a bug in the Utilities app, find its root cause, and write a short fix plan to .claude/work/specs/<id>.md without changing production code. Use for /bug <description>, or when the user reports something broken and wants it planned before it's fixed.
argument-hint: <description of the bug>
---

# Bug investigation → fix plan

Investigate: **$ARGUMENTS**

## Target ID
Derive a short kebab-case ID from the description, prefixed with the tool when it's tool-specific (e.g. `wealth-xirr-negative`, `challan-photo-missing`). If the argument is empty, ask for a description.

## Ground rules
1. **Investigation only.** No production code changes. You may add a temporary reproduction test, but revert it before finishing; `git status --short` must show nothing new apart from `.claude/work/`.
2. **Root cause, not symptom.** No defensive null checks or UI workarounds that hide bad state.
3. **Scope = what the user reported.** Other oddities you notice go under *Out of scope*, not into the plan. Anything that needs a visual, UX or product choice goes under *Open questions* — don't decide it.
4. **Verify every existing symbol** you name with `grep`/file reads. Mark anything new as `[NEW]` with its Kotlin signature.

## Steps
1. **Reproduce.** Prove the bug with at least one concrete signal:
   - a failing (existing or temporary) unit test: `.claude/scripts/check.sh --tests '*SomeTest'`
   - behaviour on the device/emulator (`/run-app`, `adb logcat`), or
   - a deterministic trace: input → code path → wrong output, citing `file:line`.
   If it can't be reproduced, say so and what you tried; don't guess a fix.
2. **Find callers.** Grep the root-cause symbol across `app/src/main` and `app/src/test` so the plan lists every affected file.
3. **Size check.** If the fix needs a big cross-tool refactor, say so and suggest splitting it.
4. **Write `.claude/work/specs/<id>.md`:**

```markdown
# Bug: <title>

- **ID**: `<id>`
- **Type**: BUG
- **Tool**: <wealth-tracker | challan-tracker | wifi-usage | cricket-stats | cricket-toss | core>
- **Branch**: `fix/<id>`
- **Created**: <date -u "+%Y-%m-%d %H:%M UTC">

## Reported symptom
<The user's own words, quoted.>

## Reproduction
<Command / test / trace proving it, with file:line.> Why existing tests missed it: <…>

## Root cause
<file:line and the mechanism.>

## Fix
<What changes, where. Existing symbols verified; new ones marked [NEW] with signature.>
<If a Room schema changes: which database, and that the /wealth-db-migration steps apply.>

## Regression test
<Test file + test name + what it asserts. Must fail before the fix and pass after.>

## Acceptance criteria
- [ ] Regression test fails before the fix, passes after
- [ ] <criterion traced to the reported symptom>
- [ ] `.claude/scripts/check.sh` passes

## Affected files
- `path/File.kt` (modified / new)

## Out of scope
None | <things noticed but not reported>

## Open questions
None | <product/UX choices with options — implementation waits for the user's answer>
```

5. **Hand off.** Tell the user the root cause in two or three sentences, any open questions, and the spec path. Next step: `/implement <id>` once they're happy with the plan.
