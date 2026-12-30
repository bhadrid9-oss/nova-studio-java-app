# Nova Studio Bridge (VS Code extension)

Local-only companion extension for Nova Studio. It starts a small HTTP server
bound to `127.0.0.1` and writes its port and random auth token to
`~/.config/nova-studio/vscode-bridge.json` (mode `0600`). Nova Studio reads that
file, authenticates with `Authorization: Bearer <token>`, and uses the loopback
API to:

- open a file in VS Code (optionally at a line)
- list open editors and workspace folders
- run an existing VS Code task by name
- read diagnostics for a file or the whole workspace

The extension never makes outbound network requests and has no telemetry.

## Build and install

From the repository root:

```bash
scripts/install-vscode-bridge.sh
```

The script installs dev dependencies if needed, compiles with TypeScript,
packages `nova-bridge.vsix` with `@vscode/vsce` (`npm run package`), and
installs it with `code --install-extension` (falling back to `codium`,
`code-oss`, or Flatpak VS Code). Reload VS Code after installing.
