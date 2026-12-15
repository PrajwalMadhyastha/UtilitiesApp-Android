---
name: add-tool
description: Add a new tool (feature module) to the Utilities app's home hub — registry entry, route, nav graph wiring, screen/ViewModel/factory, and optional Room database. Use when the user wants a new utility or wants a placeholder tool (Passwords, Workout Tracker) built out.
---

# Add a tool

Follow the shape of existing tools; `tools/challantracker/` is the cleanest recent example.

1. **Package**: `app/src/main/java/com/prajwal/utilities/tools/<toolname>/` (lowercase, no separators), containing
   - `<Tool>Screen.kt` — top-level composable taking `viewModel` and `onNavigateBack: () -> Unit`. Use a `Scaffold` + `TopAppBar` with a back arrow like the other tools.
   - `<Tool>ViewModel.kt` — exposes `StateFlow` UI state; no Android `Context` held.
   - `<Tool>ViewModelFactory.kt` — hand-written `ViewModelProvider.Factory` (no DI framework in this app).
   - `data/` — repository, `<Tool>Preferences.kt` (DataStore) if needed, `db/` for Room, `network/` for Retrofit/Moshi.
   - `components/` for sub-composables once the screen file grows past a few hundred lines.
2. **Route**: add an `object` to `core/navigation/Screen.kt` (`"<tool_id>"`, sub-screens as `"<tool_id>/<sub>"`).
3. **Registry**: add a `ToolDefinition` to `core/navigation/ToolRegistry.kt` with a Material icon.
4. **Nav graph**: add a `composable(Screen.X.route) { ... }` in `core/navigation/AppNavGraph.kt`. Build the database/repository inside it with `remember { }` and the ViewModel with `viewModel(factory = ...)` so nothing initialises before the tool is opened.
5. **Room** (if persisting): own database class per tool, singleton `getDatabase(context)` like the others. If the data is user-entered and not re-fetchable, set `exportSchema = true` and plan for migrations from day one (see `/wealth-db-migration` for the pattern).
6. **Background work**: schedule in `UsageTrackerApp.onCreate` with a unique work name; prefer on-demand over periodic to save battery.
7. **Secrets/API keys**: `local.properties` → `buildConfigField` in `app/build.gradle.kts`. Never hardcode.
8. **Tests**: put pure logic (parsers, calculators) in plain Kotlin and add JVM tests under `app/src/test/java/com/prajwal/utilities/tools/<toolname>/`.
9. **Docs**: add the tool to `README.md` "Available Tools" and to the tools list in `CLAUDE.md`.
10. Verify: `./gradlew testDebugUnitTest assembleDebug` (with JAVA_HOME set), then `/run-app` and open the tool from the home hub.
