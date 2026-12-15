---
name: ship-pr
description: Push an audited Utilities app branch and open a PR to main, after confirming the audit approved the exact commit and the checks pass. Use for /ship-pr [id].
argument-hint: "[id]"
disable-model-invocation: true
---

# Ship a PR

Ship: **$ARGUMENTS** (or the current branch)

## Resolve
`<id>` given, or strip `fix/` / `feature/` from the current branch. On `main`, stop and ask.

## Never change code here
If anything needs fixing, stop and point to `/implement <id>` then `/audit <id>`.

## Pre-flight (stop at the first failure and say which)
1. **Clean tree**: `git status --porcelain --untracked-files=no` is empty.
2. **Approved audit**: `.claude/work/audits/<id>.md` exists and says `Verdict: APPROVED`. Missing → `/audit <id>`.
3. **Audited commit is HEAD**: the hash in *Branch & commit* equals `git rev-parse HEAD`. Newer commits → `/audit <id>` again.
4. **Merges cleanly with main**: `git fetch origin main`, then `git merge-tree --write-tree origin/main HEAD` (non-zero exit = conflict). On conflict, stop and ask how the user wants to bring in main.
5. **Checks pass now**: run `.claude/scripts/check.sh` (background if needed). Anything but PASS stops the ship.

## Deliver
1. If `gh pr list --head <branch> --state open` already shows a PR, report it and ask before changing it.
2. `git push -u origin <branch>`
3. Write the body to a scratchpad file and run `gh pr create --base main --head <branch> --title "<title>" --body-file <file>`.
   - **Title**: the Conventional Commit style used in this repo, e.g. `feat(wealth-tracker): …`.
   - **Body**:
     ```markdown
     ## Summary
     <What changed and why, from the plan or request.>

     ## Changes
     <Short file-level breakdown from `git diff --stat origin/main...HEAD`.>

     ## Acceptance criteria
     <Checklist from the plan, ticked.>

     ## Verification
     - Audit: APPROVED at `<short hash>`
     - Build + unit tests (`.claude/scripts/check.sh`): PASS, <N> tests
     - On device: <what was checked via /run-app, or "not checked">

     🤖 Generated with [Claude Code](https://claude.com/claude-code)
     ```
4. Report the PR URL and the CI status (`gh pr checks <PR>`; the `Android CI` workflow runs on PRs to main). Don't merge — that's the user's call.
