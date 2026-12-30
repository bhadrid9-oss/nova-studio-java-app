#!/usr/bin/env bash
# Antigravity CLI — stub. The vendor does not document a stable CLI or extension
# interface we can safely target, so Nova Studio ships it as an honest stub.
# See NOTES.md and AntigravityConnector.java for details.

set -euo pipefail

PROG=$(basename "$0")

# ——————————————————————————————————————————————————————————————————
# Helper: always outputs "Not available yet" and exits non-zero
# ——————————————————————————————————————————————————————————————————
stub_message() {
    echo "Antigravity: Not available yet — no documented CLI or extension interface for Nova Studio to target." >&2
    exit 1
}

# ——————————————————————————————————————————————————————————————————
# Command: list-tools  (always stub)
# ——————————————————————————————————————————————————————————————————
cmd_list_tools() {
    echo "Antigravity tools: (none — stub, no documented CLI)"
    # Intentionally not exiting 0 so callers can detect the stub state
    exit 1
}

# ——————————————————————————————————————————————————————————————————
# Command: run  (always stub)
# Usage: antigravity-cli run <action> [args...]
# ——————————————————————————————————————————————————————————————————
cmd_run() {
    local action="${1:-}"
    shift || true
    echo "Antigravity: Not available yet — cannot run \"${action}\". No documented CLI/extension interface." >&2
    exit 1
}

# ——————————————————————————————————————————————————————————————————
# Command: status  (reports stub state)
# ——————————————————————————————————————————————————————————————————
cmd_status() {
    echo "Antigravity connector status: unavailable (stub)"
    echo "Reason: no documented CLI or extension interface targeted by Nova Studio"
    exit 0
}

# ——————————————————————————————————————————————————————————————————
# CLI entry point
# ——————————————————————————————————————————————————————————————————
main() {
    if [ $# -lt 1 ]; then
        echo "Usage: $PROG <command> [args...]" >&2
        echo "Commands: status, list-tools, run <action>" >&2
        exit 1
    fi

    local cmd="$1"; shift

    case "$cmd" in
        status)
            cmd_status
            ;;
        list-tools)
            cmd_list_tools
            ;;
        run)
            if [ $# -lt 1 ]; then
                echo "Usage: $PROG run <action>" >&2
                exit 1
            fi
            cmd_run "$@"
            ;;
        *)
            echo "Unknown command: $cmd" >&2
            echo "Commands: status, list-tools, run <action>" >&2
            exit 1
            ;;
    esac
}

main "$@"