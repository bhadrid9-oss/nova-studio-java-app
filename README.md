# Nova Studio

[![Java 21](https://img.shields.io/badge/Java%2021-%EF2B992C?logo=java)](https://java.com)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSES.md)
[![Ollama](https://img.shields.io/badge/Ollama-local-orange)](https://ollama.com)

Nova Studio is a **local-first desktop studio for AI teammates**. Each teammate ("bot") 
gets its own charter (`agents.md`), an append-only memory (`memory.md`), a private 
workspace, a sandboxed shell, resource caps and its own model. Everything runs on your 
machine through [Ollama](https://ollama.com); no account, no telemetry, no cloud required. 
Remote OpenAI-compatible endpoints are supported as an *opt-in* fallback.

![Nova Studio](assets/novastudio.svg)

- **Java 21 + JavaFX** desktop app (no Electron/Tauri/Rust), Gradle Kotlin DSL build.
- **Local models via the official Ollama HTTP API** (`/api/tags`, `/api/pull`,
  `/api/show`, `/api/chat`, `/api/generate`, `/api/delete`).
- **Per-bot isolation** with Bubblewrap (Podman fallback): a fresh user/pid/net
  namespace, a private HOME, only the workspace writable, optional network toggle,
  and per-bot CPU/RAM/disk caps through the user systemd slice.
- **Agent loop with structured tool calls**: the model answers with a JSON object
  (Ollama `format` schema), tools run inside the sandbox, and a hard step limit plus
  a Stop button keep it bounded. Plain streaming chat mode is one toggle away.
- **Connectors (all opt-in per bot)**: local CLI, Blender (headless `bpy`), VS Code
  bridge (local-only companion extension in `extensions/vscode-nova`), Gmail via
  Google's official OAuth loopback flow with PKCE, and generic **MCP servers over
  stdio JSON-RPC**. Sensitive actions always ask first unless the bot has
  auto-approve on.
- **Fallback chains**: `remote → local → tiny local` on quota / rate-limit / network
  failures, preserving the conversation; switches are toasted and written to
  `memory.md`. Partial answers are never duplicated.
- **Secrets** live in libsecret (`secret-tool`) when available, otherwise in an
  AES-GCM encrypted file. They are never stored in SQLite.

## Requirements

- Linux with a JDK 21 (Temurin recommended). If the Java on your `PATH`/`JAVA_HOME`
  is missing or newer than 23, `./gradlew` automatically uses the JDK 21 bundled at
  `../.tools/jdk21` — no environment setup needed
- [Ollama](https://ollama.com) running locally (`ollama serve`), at least one model
  pulled, e.g. `ollama pull llama3.2:3b`
- `bubblewrap` (recommended) or `podman` for sandboxing; without either, bots run in
  a clearly marked local fallback mode
- Optional: `secret-tool` (libsecret), `blender`, `python3` for connectors
- Optional: VS Code and `node`/`npm` to build and install the Nova Studio companion
  extension (`scripts/install-vscode-bridge.sh`)

## Run

```bash
./gradlew run          # dev launch
./gradlew test         # unit + integration tests (integration skips without Ollama)
./gradlew jpackageImage  # self-contained app image in build/jpackage/NovaStudio
```

The jpackage task also writes `build/jpackage-desktop/novastudio.desktop` and the
app icon. To install the `.desktop` entry manually, copy
`packaging/novastudio.desktop` to `~/.local/share/applications/` and put
`assets/novastudio.svg` on your icon theme path as `novastudio.svg`.

First run: Nova Studio checks that Ollama answers at `http://localhost:11434`
(configurable in **Setup**) and shows the install/pull instructions if it does not.

### VS Code bridge

The **Links** tab lists the opt-in bridges. To enable VS Code:

```bash
scripts/install-vscode-bridge.sh   # compile + package VSIX + install extension
```

The script uses `code --install-extension` (falling back to `codium`, `code-oss`,
or Flatpak VS Code). Reload/restart VS Code; the extension starts a loopback-only
server on `127.0.0.1` and writes its port and random auth token to
`~/.config/nova-studio/vscode-bridge.json` (mode `0600`). Click **Reload MCP** in
Nova Studio's Links tab — the VS Code card becomes available only when that
extension server answers an authenticated health probe.

The bridge exposes open file (optional line), list open editors/workspace folders,
run task by name, and diagnostics for a file or the whole workspace. Running a task
and opening a file outside the bot workspace always go through the risky-action
confirmation. No outbound network requests are made, and no private VS Code APIs
are used.

## Create a teammate

1. Press **+** in the sidebar (or **Ctrl K → New teammate**).
2. Give it a name and a mission — the mission becomes the charter in `agents.md`.
3. Pick an installed model. The **Models** tab shows a RAM fit badge for every model
   on your machine (green = fits, yellow = tight, red = too big) plus the model's
   license, pulled live from Ollama's `/api/show`.
4. Chat in **Chat** mode for quick answers, or **Agent** mode to let it plan, run
   tools in its sandbox and log everything to `memory.md`.

## Data layout

All mutable state lives under one folder so you can back it up or delete it as a unit
(`NOVA_HOME` overrides the default `~/NovaStudio`):

```
~/NovaStudio/
├── studio.db            # SQLite: bots, chat history, settings
├── models.json          # editable model catalog (seeded from the bundled one)
├── secrets.enc          # AES-GCM secret fallback (libsecret is preferred)
├── connectors/mcp.json  # MCP server definitions
├── bots/<slug>/
│   ├── agents.md        # charter (the agent may rewrite the Plan section)
│   ├── memory.md        # append-only log; nothing ever truncates it
│   ├── config.toml      # human-readable mirror of the bot's settings
│   ├── workspace/       # mounted at /work inside the sandbox
│   └── home/            # private HOME inside the sandbox
├── trash/               # archived bots
└── logs/
```

## Architecture

```
app.novastudio
├── ui          # JavaFX shell: sidebar, chat, right dock, Ctrl+K palette, themes
├── bots        # Bot model, SQLite store, workspace layout, agent loop, tools
├── models      # hardware detection, RAM fit calculator, Ollama client, providers
├── sandbox     # Sandbox interface + bubblewrap/podman/local, path-escape guard
├── connectors  # CLI, Blender, VS Code bridge, Gmail OAuth, MCP stdio, approvals
├── fallback    # ordered model targets + switch events
├── memory      # append-only memory.md writer
├── builder     # REA `Builder` interface for "recreate anything" tasks
└── util        # paths, JSON, process runner, SQLite, settings, secret stores
```

The VS Code companion extension lives in `extensions/vscode-nova/` (TypeScript,
compiled and packaged with `@vscode/vsce` by `scripts/install-vscode-bridge.sh`).

Never the JavaFX thread: every model call, sandbox exec, pull and connector call runs
on a virtual thread; UI updates are marshalled with `Platform.runLater`.

### Agent loop

One JSON step per turn — `{"thought","say","tool","args"}` — requested through
Ollama's structured `format` parameter. Built-in tools (`list_files`, `read_file`,
`write_file`, `run_command`, `install_package`, `delete_file`, `update_plan`, `rea`,
`finish`) plus any connector tools enabled for the bot. File tools resolve through
`SandboxPaths`, which rejects absolute paths, `..` traversal and symlink escapes.
Installs stay inside the bot (`pip --user`, `npm -g --prefix`, `cargo --root`);
anything above 500 MB asks first. Commands run via `bwrap` with `--unshare-all`,
read-only `/usr`/`/etc`, `--tmpfs /tmp` and the workspace bound at `/work`.

### Fallback chains

Each bot stores an ordered chain, e.g. `nvidia:meta/llama-3.1-8b-instruct →
ollama:llama3.2:3b → ollama:qwen2.5:0.5b`. Quota (402), rate-limit (429) and network
failures switch to the next target *before* any token is emitted, so a partial answer
is never repeated; after tokens have been emitted the error is surfaced instead.
Switches are toasted and appended to `memory.md`.

### Remote API keys (NVIDIA, Google)

Open **Settings → Remote models** and paste a key — stored in libsecret or the
AES-GCM encrypted fallback, never in SQLite. Use **Test key & list models** to verify
it against `GET /v1/models`:

- **NVIDIA NIM**: `nvapi-…` key, free at [build.nvidia.com](https://build.nvidia.com).
  Base URL defaults to `https://integrate.api.nvidia.com/v1`. Use `nvidia:<model-id>`,
  e.g. `nvidia:meta/llama-3.1-8b-instruct`.
- **Google Gemini**: `AIza-…` key, free at [aistudio.google.com](https://aistudio.google.com).
  Base URL defaults to Google's OpenAI-compatible endpoint
  `https://generativelanguage.googleapis.com/v1beta/openai`. Use `google:<model-id>`,
  e.g. `google:gemini-3.8-flash`.

Set these as a bot's model or as fallback-chain entries; the base URL is editable, so
any OpenAI-compatible deployment of these vendors works the same way.

## Security notes

- Sandbox paths are validated against traversal **and** symlinked parents.
- Commands are always executed as an argv list, never through a host shell string.
- Gmail uses Google's official installed-app OAuth flow (system browser, loopback
  redirect, PKCE, state check); only `gmail.readonly` + `gmail.send` scopes.
- The VS Code bridge uses a local-only companion extension (`extensions/vscode-nova`)
  whose loopback HTTP server binds `127.0.0.1`, requires a random bearer token from
  `~/.config/nova-studio/vscode-bridge.json` (`0600`), and refuses requests without
  it. The Antigravity connector is an honest stub labelled **Not available yet**
  until the vendor documents a CLI or extension interface (see `NOTES.md`).
- Model licenses are shown in the UI and shipped in `LICENSES.md`.

## Build

[See BUILD.md for cross-platform build instructions](./BUILD.md)

## License

Nova Studio's own code and assets are MIT licensed (see `LICENSE` file).
