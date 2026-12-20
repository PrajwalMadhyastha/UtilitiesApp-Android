# CLAUDE.md

Guidance for Claude Code in this repository. This is **Prajwal's personal Android utilities app** — single user, sideloaded on their own device, never published to the Play Store. Optimise for the owner's day-to-day use, not for generality.

## Working alongside Antigravity (AGY)

This repo is also worked on by Google Antigravity. Its instructions, rules, skills and knowledge live **outside the repo** under `~/.gemini/` (e.g. `~/.gemini/config/rules/`, `~/.gemini/config/plugins/android-cli-plugin/`).

- Never edit, move or delete anything under `~/.gemini/`, and don't create AGY-style files in this repo (`AGENTS.md`, `GEMINI.md`, `.agent/`, `.agents/`). Claude's own setup is this file plus `.claude/`.
- The `finlight_*` rules in `~/.gemini/config/rules/` belong to a **different project** (Finlight). Don't apply them here.
- AGY may be editing at the same time. Before starting work, run `git status` and `git log -3`. Don't revert, reformat or "clean up" changes you didn't make; if the tree has unexpected edits, ask before touching those files.
- Don't switch branches, stash, rebase or reset unless asked — that would pull the rug from under AGY.

## Build, test, run

There is **no system JDK**. Every Gradle command needs Android Studio's bundled JBR:

```bash
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew assembleDebug          # build
./gradlew testDebugUnitTest      # JVM unit tests (app/src/test)
./gradlew installDebug           # install on the connected device/emulator
```

- **The verification gate is `.claude/scripts/check.sh`** (sets JAVA_HOME itself; builds the debug APK and reruns all unit tests, ~1 min; log in `.claude/work/check.log`). Run it before calling any code change done. Extra args go to Gradle: `.claude/scripts/check.sh --tests '*MilestoneCalculatorTest'`.
- CI: `.github/workflows/android-ci.yml` runs the same build + unit tests on every PR to `main`.
- `adb` is at `/opt/homebrew/bin/adb`; the `android` CLI (`android layout`, `android screen`) is installed for device inspection. Launch the app with `adb shell am start -n com.prajwal.utilities/.ui.MainActivity`.
- The `/run-app` skill (`.claude/skills/run-app`) covers build → install → launch → screenshot.
- There is no ktlint/detekt configured; follow `kotlin.code.style=official` and match surrounding code.
- `test.kt` at the repo root is a committed scratch script, not part of the build. Leave it alone.

## Secrets

`local.properties` (gitignored) holds the router IP/username/password and `rapidapi.key`; they are injected into `BuildConfig` in `app/build.gradle.kts`. Never print, log, commit or copy their values anywhere. Never hardcode new secrets — add them to `local.properties` + `buildConfigField` the same way.

## Architecture

Single `:app` module, package `com.prajwal.utilities`. Kotlin, Jetpack Compose (Material 3), MVVM, Room, DataStore, WorkManager, Retrofit + Moshi, Coil, Vico charts. No DI framework — dependencies are wired by hand.

- `core/navigation/ToolRegistry.kt` — list of tools shown on the home hub.
- `core/navigation/Screen.kt` — sealed route definitions.
- `core/navigation/AppNavGraph.kt` — the `NavHost`. Each tool's repository / ViewModel (via a hand-written `ViewModelProvider.Factory`) is created **inside its own `composable {}`** so nothing runs until the tool is opened.
- `UsageTrackerApp.kt` — schedules WorkManager jobs (`UsageWorker` every 15 min; `PortfolioSyncWorker` daily at 06:00) and registers `BiometricSessionManager`.
- `tools/<tool>/` — each tool is self-contained: `XScreen.kt`, `XViewModel.kt`, `XViewModelFactory.kt`, `data/` (repository, preferences, `db/`, `network/`), `components/`, optional `tabs/`, `worker/`.

Tools: `wifiusage` (Airtel router scraping), `crickettoss`, `cricketstats`, `wealthtracker` (by far the largest and most active), `challantracker` (Bangalore traffic fines, RapidAPI + Karnataka One WebView sync), `devices` (aquarium smart plug via the home device-bridge REST API; URL + token in its settings, optional `devicebridge.url` / `devicebridge.token` in `local.properties`), plus placeholder `passwordmanager` and `workouttracker`.

To add a new tool, use the `/add-tool` skill.

## Databases — handle with care

Each tool owns its own Room database. They are **not** equally disposable:

| Database | Version | On schema change |
|---|---|---|
| `WealthDatabase` (`wealth_tracker_database`) | 11 | **Real financial data. Always write a `Migration`, never destructive.** Schemas exported to `app/schemas/`. |
| `CricketStatsDatabase` | 3 | Real data. Write a migration. |
| `ChallanDatabase`, `CricketTossDatabase`, `AppDatabase` (wifi) | 1 | `fallbackToDestructiveMigration()` — re-fetchable, but still ask before bumping. |

For any `WealthDatabase` change, follow the `/wealth-db-migration` skill (migration + exported schema + backup model).

## Domain conventions (Wealth Tracker)

- Money is INR. Format with `MilestoneCalculator.formatInr(...)` (lakhs/crores) — it respects the global "hide values" mask (`isValuesHidden`), so any new money display must go through it or honour that flag.
- Price/NAV sources: Moneycontrol, AMFI, mfapi.in, Yahoo Finance (`data/network/MarketDataRepository.kt`). Sync problems surface in the in-app Sync Status / diagnostics screen — extend that rather than adding ad-hoc logging.
- Backup/restore (`BackupModels.kt`) must stay backward-compatible: new fields get defaults so older backup JSON still imports.
- Pure calculation logic (XIRR, milestones, dividends, category summaries, parsers) lives in plain Kotlin objects/classes and has JVM unit tests in `app/src/test`. Add or update a test when changing that logic.

## Git

- `main` is the default branch; work happens on branches cut from `origin/main` (`fix/<id>`, `feature/<id>`) merged via PR on `PrajwalMadhyastha/UtilitiesApp-Android`. There's no `develop` branch and GitHub issues aren't used.
- Commit style: Conventional Commits with the tool as scope, e.g. `feat(wealth-tracker): …`, `fix(challan-tracker): …`.
- Only commit or push when asked (running `/implement` or `/ship-pr` counts as asking for that step).

## Workflow skills

A deliberately light pipeline for a personal app. Each step is optional; small changes can go straight to `/implement <description>`.

| Step | Skill | Output |
|---|---|---|
| Plan | `/bug <description>` or `/feature <description>` | `.claude/work/specs/<id>.md` (no code changes) |
| Build | `/implement <id>` | commit on `fix/<id>` / `feature/<id>`, `check.sh` passing |
| Review | `/audit <id>` | a fresh `auditor` subagent writes `.claude/work/audits/<id>.md`: APPROVED / CHANGES REQUESTED |
| Fix review findings | `/implement <id>` again | new commit, then `/audit <id>` again |
| Deliver | `/ship-pr <id>` | push + PR to `main` (user-invoked only; never merges) |

- `<id>` is a short kebab-case name prefixed with the tool, e.g. `wealth-xirr-negative`.
- `.claude/work/` holds plans, audits and the check log. It's gitignored: plans are working notes, not history.
- Plans with **Open questions** wait for the user's answer before `/implement` builds anything.
- These are Claude-only. AGY doesn't read `.claude/`; if AGY should join the pipeline later, its own copies would be set up separately, with the user's say-so.
