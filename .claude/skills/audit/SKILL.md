---
name: audit
description: Independent review of a Utilities app branch against its plan or request, run by a fresh auditor agent with no knowledge of how the code was written; writes .claude/work/audits/<id>.md with an APPROVED / CHANGES REQUESTED verdict. Use for /audit [id], after /implement and before /ship-pr.
argument-hint: "[id]"
---

# Audit

Audit: **$ARGUMENTS** (or the current branch)

## Resolve
- `<id>` given, or strip `fix/` / `feature/` from the current branch. On `main`, ask.
- The branch must be `fix/<id>` or `feature/<id>`, compared against `origin/main` (`git fetch origin main`).

## Who audits
The review must come from a reviewer that didn't write the code.
- **If you are the main session**: don't audit yourself. Launch a fresh `auditor` subagent (`.claude/agents/auditor.md`) with exactly: "Run the `audit` skill (`.claude/skills/audit/SKILL.md`) for `<id>`." Give it nothing else — no summary of the work, no hints. When it finishes, read `.claude/work/audits/<id>.md` yourself and report the verdict and findings to the user.
- **If you are the `auditor` subagent**: do the audit below.

## The audit (auditor only)
Sources of truth, and only these: `.claude/work/specs/<id>.md` if it exists (otherwise the commit messages on the branch), `git diff origin/main...HEAD`, and the current tree. Don't read an earlier audit report for this ID before writing yours.

Check:
1. **Intent**: Does the diff do what the plan/request asked — every acceptance criterion? Is a bug's root cause fixed, or only masked?
2. **Correctness**: Logic errors, null/empty cases, date/timezone edges, coroutine/dispatcher misuse, state that survives recomposition wrongly, leaks of `Context` into ViewModels.
3. **Wiring**: ViewModel constructor changes reflected in the factory and `AppNavGraph.kt`; new routes in `Screen.kt`/`ToolRegistry.kt`.
4. **Data safety**: Room schema changed → version bumped, migration written and registered, schema JSON exported (`app/schemas/`) for `WealthDatabase`; nothing destructive for real data; backup JSON still imports old files.
5. **Privacy & secrets**: no secrets in code or logs; money displays respect "hide values".
6. **Tests**: a real regression test for bugs; tests assert behaviour (not mocks or tautologies); changed pure logic is covered.
7. **Scope**: changes outside the plan/request are flagged.
8. **Checks**: run `.claude/scripts/check.sh` (background if needed) on the branch as it is. FAIL → a must-fix finding.

Don't edit code, commit or push.

## Report → `.claude/work/audits/<id>.md` (overwrite)

```markdown
# Audit: <id>

- **Date**: <date -u "+%Y-%m-%d %H:%M UTC">
- **Branch & commit**: `<branch>` at `<git rev-parse HEAD>` (vs origin/main at `<short hash>`)
- **Verdict**: APPROVED | CHANGES REQUESTED
- **Check**: PASS | FAIL — <tests run / failures>

## Summary
<2–4 sentences: does it do what was asked?>

## Must fix
None | 1. `file:line` — problem — what to do

## Should fix
None | 1. `file:line` — …

## Good
<What's done well, briefly.>
```

Verdict rules: `CHANGES REQUESTED` if anything is under *Must fix*, the check failed, or there are uncommitted changes to tracked files (the audited commit wouldn't be what ships). *Should fix* items alone don't block.

Next step for the user: APPROVED → `/ship-pr <id>`; CHANGES REQUESTED → `/implement <id>` (fixes the findings), then `/audit <id>` again.
