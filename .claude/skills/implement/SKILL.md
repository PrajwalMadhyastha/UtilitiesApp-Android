---
name: implement
description: Build a planned bug fix or feature for the Utilities app on its own branch from main, run the checks, and commit. Also fixes the findings of a CHANGES REQUESTED audit. Use for /implement <id> (a plan in .claude/work/specs/) or /implement <short description> for small changes that don't need a plan.
argument-hint: <id | short description>
---

# Implement

Implement: **$ARGUMENTS**

## Resolve the target
- **An ID with a plan** (`.claude/work/specs/<id>.md` exists): the plan is the source of truth. Take its `Type` and `Branch`.
  - If its **Open questions** isn't `None` and the answers aren't recorded in the plan, stop and ask the user first. Record their answers in the plan.
- **A description with no plan**: fine for small, obvious changes. Derive a kebab-case `<id>` (tool-prefixed); branch `fix/<id>` for fixes, `feature/<id>` otherwise. If the change turns out non-trivial (schema change, several screens, unclear behaviour), stop and suggest `/bug` or `/feature` first.
- **No argument**: use the current branch's ID (strip `fix/` / `feature/`); on `main`, ask.
- **Re-run after an audit**: if `.claude/work/audits/<id>.md` exists with `Verdict: CHANGES REQUESTED`, this run's job is to fix every item in its *Must fix* list (and *Should fix* unless the user said otherwise), then re-check and commit. Same branch.

## 1. Branch (AGY may be working in this checkout too)
1. `git status --short` — if there are uncommitted changes you didn't make, stop and ask; don't stash or discard them.
2. If already on the target branch, stay. Otherwise: `git fetch origin main` and `git switch -c <branch> origin/main`. If the branch exists, switch to it and confirm it's for this target. Never commit to `main`.

## 2. Build it
- Follow `CLAUDE.md` conventions: hand-written ViewModel factories (update the factory and `AppNavGraph.kt` if a constructor changes), `MilestoneCalculator.formatInr` for money, secrets via `local.properties`.
- **Bugs: test first.** Write the regression test, run it (`.claude/scripts/check.sh --tests '*ThatTest'`), see it fail, then fix.
- **Schema changes**: follow `/wealth-db-migration` for `WealthDatabase`; write a migration for `CricketStatsDatabase`; ask before bumping the destructive ones.
- Add/update unit tests for changed pure logic (calculators, parsers, repositories' non-Android parts).
- Stay in scope: only what the plan or request covers.

## 3. Check
1. Cross-check the diff (`git diff origin/main...HEAD` plus uncommitted) against every acceptance criterion.
2. Run `.claude/scripts/check.sh` (background it if it might exceed ~2 minutes). It must PASS. On FAIL, read `.claude/work/check.log`, fix, re-run.
3. **UI changes**: if a device is attached, use `/run-app` to look at the changed screen and take a screenshot. If it's behind the Wealth Tracker biometric lock, ask the user to unlock or to check it themselves. Say plainly what you did and didn't verify on device.

## 4. Commit
- Stage only the files for this change (never `.claude/work/`, never `local.properties`).
- Message: `fix(<tool>): <summary>` / `feat(<tool>): <summary>` — tool scope as in `git log` (`wealth-tracker`, `challan-tracker`, `wifi-usage`, …). Don't push.

## 5. Report
Branch, commit hash, check result (tests run/failed), what was verified on device. Next step: `/audit <id>`.
