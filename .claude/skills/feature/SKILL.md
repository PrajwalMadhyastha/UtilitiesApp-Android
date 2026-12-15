---
name: feature
description: Scope a new feature or change for the Utilities app, check its impact on data, UI and navigation, and write a short implementation plan to .claude/work/specs/<id>.md without changing code. Use for /feature <description>, or when the user wants a feature planned before it's built.
argument-hint: <description of the feature>
---

# Feature → implementation plan

Plan: **$ARGUMENTS**

## Target ID
Short kebab-case ID, prefixed with the tool (e.g. `wealth-sip-reminders`, `challan-export-csv`). A whole new tool gets the tool's name (and the plan follows `/add-tool`). Empty argument → ask.

## Ground rules
1. **Planning only.** Don't change code. `git status --short` must show nothing new apart from `.claude/work/`.
2. **Build what was asked.** Extras you'd suggest go under *Out of scope*. Visual/UX/product choices the request leaves open go under *Open questions* with options — don't pick for the user.
3. **Verify every existing symbol** with `grep`/file reads; mark new ones `[NEW]` with their Kotlin signature.
4. Keep it proportionate: a small change gets a short plan.

## Steps
1. **Understand the current code** for the area: screen, ViewModel, repository, DAO/entities, preferences, workers, nav routes. Read before proposing.
2. **Impact check** — answer each briefly:
   - **Data**: new/changed Room entities? Which database? Real data (`WealthDatabase`, `CricketStatsDatabase`) needs a migration → `/wealth-db-migration` steps. Backup format (`BackupModels.kt`) affected?
   - **UI**: which screens/tabs/dialogs; money shown via `MilestoneCalculator.formatInr` (honours "hide values").
   - **Wiring**: ViewModel constructor change → update its hand-written factory and `AppNavGraph.kt`. New route → `Screen.kt`.
   - **Background/network**: new worker, API, or secret (`local.properties` → `buildConfigField`)?
   - **Tests**: which pure logic gets JVM unit tests.
3. **Write `.claude/work/specs/<id>.md`:**

```markdown
# Feature: <title>

- **ID**: `<id>`
- **Type**: FEATURE
- **Tool**: <tool or core>
- **Branch**: `feature/<id>`
- **Created**: <date -u "+%Y-%m-%d %H:%M UTC">

## Request
<The user's own words, quoted.>

## Design
<How it works, layer by layer: data → repository → ViewModel → UI. Existing symbols verified; new ones [NEW] with signatures.>

## Data & migration
None | <entity changes, DB version bump, migration, backup compatibility>

## Tests
<Unit tests to add/update and what they assert.>

## Acceptance criteria
- [ ] <criterion traced to the request>
- [ ] `.claude/scripts/check.sh` passes
- [ ] <UI criterion checked on device via /run-app, if there is UI>

## Affected files
- `path/File.kt` (modified / new)

## Out of scope
None | <ideas not requested>

## Open questions
None | <choices with options — implementation waits for the user's answer>
```

4. **Hand off.** Summarise the design in a few lines, list any open questions, give the spec path. Next step: `/implement <id>`.
