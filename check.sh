#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
cd "$ROOT"

write_failure() {
  local cmd="$1"
  local code="$2"
  local msg="$3"
  mkdir -p .cache
  python3 - "$cmd" "$code" "$msg" <<'PY'
import json, sys
with open(".cache/failure.json", "w", encoding="utf-8") as f:
    json.dump({"command": sys.argv[1], "exit_code": int(sys.argv[2]), "reason": sys.argv[3]}, f, ensure_ascii=False, indent=2)
PY
}

on_err() {
  local code=$?
  local cmd="${BASH_COMMAND:-unknown}"
  write_failure "$cmd" "$code" "check.sh failed"
  exit "$code"
}
trap on_err ERR

# 1. Zero direct OpenGL calls (VulkanMod safety)
if grep -rnE "GL11|GL20|GL30|RenderSystem\.gl|org\.lwjgl\.opengl" src/main/java/ core/src/main/java/ versions/*/src/main/java/ >/dev/null 2>&1; then
  write_failure "opengl_grep" 1 "direct OpenGL call found in java sources"
  echo "FAIL: direct OpenGL call found in java sources"
  exit 1
fi

# 2. Quick secrets scan
if grep -rnE "gho_|ghp_|sk-|AIza|BEGIN .*PRIVATE KEY|password[[:space:]]*=" src/ core/src/ versions/*/src/ versions/*/build.gradle browser-extension/ README* PROJECT_CONTEXT.md >/dev/null 2>&1; then
  write_failure "secrets_grep" 1 "possible secret found"
  echo "FAIL: possible secret found"
  exit 1
fi

# 3. Java compile check (fast 0-token verification)
./gradlew :core:compileJava compileJava :versions:mc-1.21.11:compileJava :versions:mc-1.21.4:compileJava :versions:mc-1.20.4:compileJava :versions:mc-1.19.4:compileJava :versions:mc-1.18.2:compileJava :versions:mc-1.16.5:compileJava --no-daemon -q

rm -f .cache/failure.json
echo "OK: apple-music-hud checks passed (0 OpenGL, 0 secrets, compileJava green)"
