#!/usr/bin/env bash
# Verification gate for the Utilities app: builds the debug APK and runs the JVM unit tests.
# Used by /implement, /audit and /ship-pr. Mirrors what .github/workflows/android-ci.yml runs.
#
# Usage: .claude/scripts/check.sh [extra gradle args, e.g. --tests '*XirrCalculatorTest']
#
# Exit: 0 PASS | 1 FAIL (see the log path printed) | 4 setup error
# Writes the full Gradle log to .claude/work/check.log (gitignored).

set -uo pipefail

ROOT=$(git rev-parse --show-toplevel 2>/dev/null) || { echo "check: not in a git repo" >&2; exit 4; }
cd "$ROOT" || exit 4

# No system JDK on this Mac: use Android Studio's bundled JBR unless JAVA_HOME is already usable (e.g. CI).
STUDIO_JBR="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
if [ -z "${JAVA_HOME:-}" ] || [ ! -x "${JAVA_HOME}/bin/java" ]; then
  [ -x "$STUDIO_JBR/bin/java" ] || { echo "check: no JDK found (set JAVA_HOME)" >&2; exit 4; }
  export JAVA_HOME="$STUDIO_JBR"
fi

mkdir -p .claude/work
LOG=.claude/work/check.log
START=$(date +%s)
HEAD_SHA=$(git rev-parse --short HEAD)
DIRTY=$([ -n "$(git status --porcelain --untracked-files=no)" ] && echo " + uncommitted changes" || echo "")

echo "check: ./gradlew assembleDebug testDebugUnitTest --rerun $* (HEAD $HEAD_SHA$DIRTY)" >&2
./gradlew assembleDebug testDebugUnitTest --rerun --console=plain "$@" > "$LOG" 2>&1
RC=$?
DUR=$(( $(date +%s) - START ))

TESTS=$(python3 - "$ROOT" "$START" <<'PY'
import glob, os, sys, xml.etree.ElementTree as ET
root, start = sys.argv[1], int(sys.argv[2])
t = f = e = s = 0; failed = []
for p in glob.glob(os.path.join(root, "app/build/test-results/testDebugUnitTest/*.xml")):
    if os.path.getmtime(p) < start - 1: continue
    try: su = ET.parse(p).getroot()
    except Exception: continue
    t += int(su.get("tests", 0)); f += int(su.get("failures", 0))
    e += int(su.get("errors", 0)); s += int(su.get("skipped", 0))
    for tc in su.findall("testcase"):
        if tc.find("failure") is not None or tc.find("error") is not None:
            failed.append(f"{tc.get('classname')}.{tc.get('name')}")
if t == 0:
    print("tests: no fresh results (up to date or not run)")
else:
    print(f"tests: {t} run, {f} failures, {e} errors, {s} skipped")
for name in failed[:20]:
    print(f"  FAILED {name}")
PY
)

if [ $RC -eq 0 ]; then
  echo "check: PASS in ${DUR}s (HEAD $HEAD_SHA$DIRTY)"
else
  echo "check: FAIL (gradle exit $RC) in ${DUR}s (HEAD $HEAD_SHA$DIRTY)"
  echo "--- last error lines ---"
  grep -E "^e: |FAILED|What went wrong|error:" "$LOG" | head -20
fi
echo "$TESTS"
echo "log: $LOG"
[ $RC -eq 0 ] && exit 0 || exit 1
