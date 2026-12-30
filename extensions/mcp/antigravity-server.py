#!/usr/bin/env python3
"""
Antigravity MCP Server — honest stub.

The vendor does not document a stable CLI or extension interface we can
safely target, so this MCP server announces itself as a stub with no tools.
No network access, no telemetry.

Usage (add to mcp.json):
  {"name":"antigravity","command":"python3","args":["extensions/mcp/antigravity-server.py"],"enabled":false}
"""

import sys
import json
import os

def send(payload):
    """Write a JSON-RPC response to stdout."""
    sys.stdout.write(json.dumps(payload) + "\n")
    sys.stdout.flush()

def main():
    for line in sys.stdin:
        line = line.strip()
        if not line:
            continue
        try:
            msg = json.loads(line)
        except json.JSONDecodeError:
            continue
        
        if "id" not in msg:
            continue
        
        method = msg.get("method")
        
        if method == "initialize":
            # MCP handshake - we're a stub server
            send({
                "jsonrpc": "2.0",
                "id": msg["id"],
                "result": {
                    "protocolVersion": "2025-06-18",
                    "capabilities": {"tools": {}},
                    "serverInfo": {
                        "name": "antigravity-mcp",
                        "version": "1.0.0",
                        "description": "Antigravity MCP server stub - no tools available"
                    }
                }
            })
        elif method == "tools/list":
            # Statically report no tools available
            send({
                "jsonrpc": "2.0",
                "id": msg["id"],
                "result": {
                    "tools": [],
                    "nextCursor": None
                }
            })
        elif method == "tools/call":
            # Reject any tool call - we have no tools
            tool_name = msg.get("params", {}).get("name", "unknown")
            send({
                "jsonrpc": "2.0",
                "id": msg["id"],
                "error": {
                    "code": -32601,
                    "message": f"Tool '{tool_name}' not available: Antigravity is a stub connector with no documented interface."
                }
            })
        else:
            send({
                "jsonrpc": "2.0",
                "id": msg["id"],
                "error": {
                    "code": -32601,
                    "message": "Method not available in Antigravity MCP stub"
                }
            })

if __name__ == "__main__":
    main()