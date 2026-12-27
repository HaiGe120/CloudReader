# CloudReader for OpenClaw and other MCP clients

CloudReader can tell an agent which book you opened, show your saved position, open a book in the paired app and move your reading position. The companion speaks [Streamable HTTP or stdio MCP](https://modelcontextprotocol.io/specification/latest/basic/transports) to the agent. The app connects to the companion over a separate, authenticated WebSocket. One running process accepts one reader.

**What you share.** Connecting lets the agent list every book's title, ID, percentage, last-opened time and revision. Book text, file paths, account details, chat history and device locations stay out of tool responses. Consider the data handling policy of the agent and any model provider it uses. Treat titles as untrusted text. The app starts with control disabled. When you enable control, an agent can affect your reading history and change a saved position that may sync to your other devices.

## 1. Set up the companion

Extract the companion on the machine that runs your MCP client. For OpenClaw this is the **Gateway host**. Use its service account and a private directory outside any shared or synced folder. Python 3.11 or newer is required. Run these commands from the extracted directory.

**macOS or Linux**

```sh
python3 -m venv .venv
.venv/bin/python -m pip install -r requirements.txt
.venv/bin/python cloudreader_mcp.py --init
```

**Windows PowerShell**

```powershell
py -3.11 -m venv .venv
.\.venv\Scripts\python.exe -m pip install -r requirements.txt
.\.venv\Scripts\python.exe cloudreader_mcp.py --init
```

Alternatively, [uv can run the script](https://docs.astral.sh/uv/guides/scripts/) and install its declared dependencies. Use `uv run --python 3.11 cloudreader_mcp.py --init` for initialization and omit `--init` when configuring the MCP host.

Run initialization **once**. It prints a pairing token and saves it to `.cloudreader/mcp-token` in the current user's home directory. Keep it private. On Windows, limit access to that account in the file's security settings. On macOS and Linux the file must be owned by the service user with mode 600 or 400. Enter the token only in CloudReader. Never paste it into a chat, put it in a URL, commit it, or pass it as a command argument.

## 2. Register the MCP server

### OpenClaw and short-lived clients

Use **persistent Streamable HTTP**. OpenClaw can create a new client for each tool call. The companion runs continuously on the Gateway host, keeping the app paired across those requests. The agent and the app each have a distinct credential.

Create a second token for the Gateway, using the same account as above. The first command prints this **client token** once. Use it only for the Gateway. Enter the original **device token** in CloudReader. Run the second command in a terminal that stays open, or use a service manager.

**macOS or Linux**

```sh
.venv/bin/python cloudreader_mcp.py --init --token-file "$HOME/.cloudreader/mcp-client"
.venv/bin/python cloudreader_mcp.py --http-port 8766 --client-token-file "$HOME/.cloudreader/mcp-client"
```

**Windows PowerShell**

```powershell
.\.venv\Scripts\python.exe cloudreader_mcp.py --init --token-file "$HOME/.cloudreader/mcp-client"
.\.venv\Scripts\python.exe cloudreader_mcp.py --http-port 8766 --client-token-file "$HOME/.cloudreader/mcp-client"
```

Use a protected service environment variable named `CLOUDREADER_MCP_CLIENT_TOKEN` for the **client token**. Load the value from the private `mcp-client` file, trimming the trailing newline. For instance, in the shell that starts a local Gateway on macOS or Linux, use `export CLOUDREADER_MCP_CLIENT_TOKEN="$(cat "$HOME/.cloudreader/mcp-client")"`. A separately managed Gateway needs this variable in its own [service environment](https://docs.openclaw.ai/help/environment). Avoid giving untrusted agents shell or file access to the service account.

In [OpenClaw's MCP settings](https://docs.openclaw.ai/tools/mcp), merge this entry into the configuration. Keep the placeholder literal so the Gateway can substitute the environment variable.

```json
{
  "mcp": {
    "servers": {
      "cloudreader": {
        "url": "http://127.0.0.1:8766/mcp",
        "transport": "streamable-http",
        "headers": { "Authorization": "Bearer ${CLOUDREADER_MCP_CLIENT_TOKEN}" },
        "enabled": true
      }
    }
  }
}
```

Use `openclaw mcp doctor cloudreader --probe` to verify discovery and `openclaw mcp configure cloudreader --approval prompt` to require tool approval on [supported OpenClaw versions](https://docs.openclaw.ai/cli/mcp). Append `--read-only` to the companion command to hide both control tools. Keep the MCP endpoint on loopback with the exact host, port and path above. Do not publish it through the reader's remote proxy.

### Clients that keep a stdio process alive

A long-running stdio client can launch the companion itself without the HTTP options or the second token. Use the absolute Python executable in the virtual environment and the absolute path to `cloudreader_mcp.py`. Start the MCP session before pairing. Disconnecting the client ends that session.

For a client that accepts a standard `mcpServers` configuration, replace both example paths. Use forward slashes for Windows JSON paths, such as `C:/Tools/CloudReaderMCP/.venv/Scripts/python.exe`.

```json
{
  "mcpServers": {
    "cloudreader": {
      "command": "/absolute/path/CloudReaderMCP/.venv/bin/python",
      "args": ["/absolute/path/CloudReaderMCP/cloudreader_mcp.py"]
    }
  }
}
```

Append `--read-only` to the argument list to expose only the three read tools. For a second device, run a separate MCP entry with its own `--port` and `--token-file`. Use the same file when running `--init`. Never share a token between devices.

## 3. Connect CloudReader

Choose **Settings → Agent access → Set up MCP** in CloudReader. Enter the address and original device token, then choose **Connect agent**. Keep the app active while issuing commands. Start with control disabled. Request confirmations in your client for both control tools. To permit changes, turn on **Allow opening books and changing progress** before connecting. Enable it only during a trusted session.

| Where the reader runs | Connection |
| --- | --- |
| Same machine as the MCP host | Use `ws://127.0.0.1:8765/reader`. |
| Android with a trusted USB debugging connection | Run `adb reverse tcp:8765 tcp:8765` for the selected test device, then use the same loopback address in the app. Remove that mapping with `adb reverse --remove tcp:8765` when finished. |
| Phone, tablet or desktop on a different host | Use a private TLS reverse proxy on the Gateway host with a valid certificate and an address such as `wss://reader.example.com/reader`. Forward only `/reader` to `127.0.0.1:8765`, retaining WebSocket upgrades and the Authorization header. Restrict access to trusted devices and disable request header logging. |

The companion always listens on IPv4 loopback. A phone's loopback address belongs to the phone itself. Remote pairing requires a private tunnel or TLS proxy that you administer. No public relay or remote access is configured automatically. The WebSocket path is for CloudReader only. Register the persistent HTTP address for OpenClaw or use the stdio command with a long-lived client.

## 4. Try it

Ask “What am I reading and how far have I got?” Then try “Open The Open Shelf” or “Move my reading position in The Open Shelf to 25%.” Ask the agent to confirm the book and desired percentage with you before changing anything.

| Tool | Inputs | Result |
| --- | --- | --- |
| `list_books` | Optional `offset` from zero and `limit` from 1 to 100 | A page of metadata and the total count. |
| `current_book` | None | Active or most recently opened book, or null. |
| `get_reading_progress` | `book_id` | Saved percentage and opaque revision. |
| `open_book` | `book_id` | `opened` or `opening`. The latter denotes a pending transition. |
| `set_reading_position` | `book_id`, `percent` from 0 to 100, `expected_revision` | `position_saved` with updated metadata. |

Use the returned UUID to distinguish identical titles. The saved percentage can have a fractional part. Timestamps are Unix seconds or null. Pass the exact revision string returned by a fresh progress read to change position. Page breaks can shift to the nearest line or page.

- **conflict** means the record changed. Read it again and confirm intent before another move.
- **read_only** means device control is disabled. **busy** means another operation is active.
- **unavailable** can indicate a disconnect or timeout. A write may already have completed. Check progress before retrying. The companion never automatically repeats a write.
- **not_found**, **unsupported** and **invalid_request** indicate a missing book, an unavailable operation or invalid arguments.

Disconnect from CloudReader to stop sharing, and stop the MCP process to close the listener. For revocation, remove the saved token file while the process is stopped and initialize a new one. A restarted host may require reconnecting the app.

## Testing

Stop any host using the same port before running these checks. Use the Python environment created above.

```sh
.venv/bin/python -B -m unittest -v
.venv/bin/python -B smoke.py --wait 120
```

The automated tests include real MCP clients over stdio and Streamable HTTP, plus a simulated reader. They verify that separate HTTP calls can use one paired app. The smoke script starts a separate MCP process, prints `READY` and waits for an app to connect. It checks read access by default. Use `--demo` **only on a disposable, unsynced library containing just the original sample book**. That mode opens the book, changes its position, reads it back and tests stale-write rejection. It leaves the changed position in place.
