#!/usr/bin/env bash
# Compile, package and install the Nova Studio VS Code companion extension.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
EXT="$ROOT/extensions/vscode-nova"
VSIX="$EXT/nova-bridge.vsix"

if [ ! -d "$EXT" ]; then
  echo "Extension source folder not found: $EXT" >&2
  exit 1
fi

find_npm() {
  if [ -n "${NPM:-}" ] && [ -x "${NPM}" ]; then
    printf '%s\n' "${NPM}"
    return 0
  fi
  if command -v npm >/dev/null 2>&1; then
    command -v npm
    return 0
  fi
  for candidate in \
    "$HOME/.unsloth/node/bin/npm" \
    "$HOME/.local/bin/npm" \
    "$HOME/.volta/bin/npm" \
    "$HOME/.local/share/fnm/aliases/default/bin/npm"; do
    if [ -x "$candidate" ]; then
      printf '%s\n' "$candidate"
      return 0
    fi
  done
  return 1
}

NPM_BIN="$(find_npm || true)"
if [ -z "$NPM_BIN" ]; then
  echo "npm was not found on PATH. Install Node.js (npm) or set NPM=/path/to/npm." >&2
  exit 1
fi

# Ensure `node` (used by npm script shebangs) resolves next to the chosen npm.
export PATH="$(dirname "$NPM_BIN"):$PATH"

cd "$EXT"
if [ ! -d node_modules ]; then
  if [ -f package-lock.json ]; then
    "$NPM_BIN" ci --no-audit --no-fund
  else
    "$NPM_BIN" install --no-audit --no-fund
  fi
fi
"$NPM_BIN" run package
if [ ! -f "$VSIX" ]; then
  echo "Packaging finished without producing $VSIX" >&2
  exit 1
fi

install_with() {
  echo "Installing $VSIX with: $*"
  "$@" --install-extension "$VSIX" --force
}

if command -v code >/dev/null 2>&1; then
  install_with code
elif command -v codium >/dev/null 2>&1; then
  install_with codium
elif command -v code-oss >/dev/null 2>&1; then
  install_with code-oss
elif [ -x /var/lib/flatpak/exports/bin/com.visualstudio.code ]; then
  install_with /var/lib/flatpak/exports/bin/com.visualstudio.code
elif command -v flatpak >/dev/null 2>&1 && flatpak info com.visualstudio.code >/dev/null 2>&1; then
  install_with flatpak run com.visualstudio.code
else
  echo "VS Code CLI not found (tried code, codium, code-oss and Flatpak VS Code)." >&2
  echo "The VSIX was built at: $VSIX" >&2
  echo "Install it manually, e.g.: code --install-extension \"$VSIX\"" >&2
  exit 1
fi

echo "Installed novastudio.nova-bridge."
echo "Reload/restart VS Code so the loopback bridge starts, then click Reload MCP in Nova Studio's Links panel."
