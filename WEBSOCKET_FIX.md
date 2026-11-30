# CrispType — WebSocket IO Error Fix & 5-Minute Cutoff Tracking

> **Purpose:** This file is the persistent handoff doc. If your model session ends mid-work, the next model must read this file first and pick up from the `## Current Status` section.

---

## Root Cause Analysis

### Problem: WebSocket I/O Error After ~30–40 seconds

**Client-side (`native_dictation.rs`):**

The last fix (`471de22`) set the underlying `TcpStream` to **non-blocking mode** (`set_ws_nonblocking(&mut socket, true)`) during the recording phase so the WebSocket thread can drain incoming server frames without blocking audio streaming. This introduced **three cascading failure modes**:

#### Bug 1 — TLS non-blocking I/O breaks `tungstenite` (the actual crash cause)
`tungstenite` v0.24 with `native-tls` does **not** support non-blocking I/O correctly on its `MaybeTlsStream::NativeTls` variant. The TLS handshake already completed, but during `socket.send(Binary(data))` or `drain_incoming()`, any single TLS record split across two kernel `read()` syscalls returns `WantRead` / `WouldBlock` on the underlying fd. `tungstenite` does **not** retry; it surfaces this as `tungstenite::Error::Io(WouldBlock)` on `send()` (not `read()`), which is not caught by the `drain_incoming` WouldBlock escape hatch — it falls through to `Err(format!("WebSocket send failed ..."))` and aborts the entire session. The ~30–40s timing is because:
- 16 kHz × 2 bytes × 1024 bytes/packet = 32 ms per packet
- After ~1000 packets (32 seconds), the TLS record buffer fills and a split-read becomes statistically inevitable
- The timing is not deterministic — varies between 25–60s depending on network MTU

#### Bug 2 — `drain_incoming` called BEFORE audio send
The event loop does `drain_incoming()` before `socket.send(Binary(data))` on every packet. If the server sends a `{"status": "clause"}` partial frame at any moment, `drain_incoming` will process it in non-blocking mode and may hit `WouldBlock` on `send()` on the next iteration.

#### Bug 3 — No recorded-audio save on error path
When `ws_result` is `Err(err)`, the code calls `show_error_and_hide(&err)` and **returns immediately** — `append_pending_history()` is never called. The 30–40 seconds of recorded PCM in `recorded_pcm` is simply dropped. The user loses their entire dictation.

**Server-side (`backend/app/main.py`):**
- **No server-side timeout on `await websocket.receive()`** — the server `while True: message = await websocket.receive()` loop waits indefinitely. When the client's TLS socket crashes and closes without a proper WebSocket close frame (because tungstenite panicked mid-send), the server's asyncio loop receives a TCP RST and raises `WebSocketDisconnect`, which is silently caught. The server is innocent here — but the absence of a `receive_timeout` means we cannot distinguish a broken client from a slow one.
- **Uvicorn is started with no `--timeout-keep-alive` override.** Default is 5 seconds, which is fine for HTTP but irrelevant for WebSocket. The real exposure is the instabox.sh tunnel (SSH port forward) which typically has a **30–40s TCP idle timeout** that closes the underlying TCP connection when no data has flowed in either direction. The `drain_incoming()` drain loop in non-blocking mode means no data flows from server→client for the entire 30–40s recording period — triggering the tunnel's idle timer and collapsing the socket from underneath tungstenite.

#### Summary of two compounding causes:
| Layer | Cause | Effect |
|---|---|---|
| Tunnel (instabox.sh) | ~30–40s TCP idle timeout fires when no server→client data flows during recording | TCP RST sent to client mid-session |
| Client (tungstenite) | Non-blocking TLS I/O + no TCP keepalive + no WebSocket ping → cannot survive TCP RST | I/O error surfaced as "WebSocket send failed" |
| Client (error path) | No `append_pending_history()` on error | 30–40s recording lost |

---

## Fix Plan

### Fix 1 — Remove non-blocking mode entirely; use a dedicated drain thread instead
Instead of flipping the socket non-blocking (which breaks TLS), split the WebSocket into a **send half** and a **receive half** using two threads sharing an `Arc<Mutex<WebSocket>>`. The sender thread only calls `socket.send(Binary(...))` and `socket.send(Text(stop))`. The drain thread only calls `socket.read()` in a tight loop with a 10ms sleep between drains. Both operate on blocking mode. This is the correct architecture for tungstenite which is not `async` and does not support split I/O out of the box.

**Simpler alternative (chosen):** Keep single-threaded WS, but:
1. Remove all `set_ws_nonblocking` calls — keep the socket in **blocking mode always**.
2. Set `SO_KEEPALIVE` + short keepalive intervals on the underlying `TcpStream` before connecting.
3. Send a WebSocket **ping frame every 15 seconds** from the audio sender thread to keep the tunnel alive.
4. The WS thread only reads when it needs to (after `stop` frame is sent); during recording it only writes.

### Fix 2 — Save audio before showing error
Move `append_pending_history` / WAV save to happen in BOTH the success path AND the error path, so recordings are never lost.

### Fix 3 — Add 5-min hard cutoff + 4-min warning sound (desktop)
The PCM reader loop already has a `300s` guard. We need:
- At **240s** (4 min): emit a "ding" sound (non-blocking) and show overlay warning.
- At **300s** (5 min): stop recording, send stop frame, process transcript.
- Sounds for: toggle on, toggle off, 4-min warning, 5-min auto-stop, dictation done.

### Fix 4 — Server: add `asyncio.wait_for` timeout on `websocket.receive()`
Wrap `await websocket.receive()` with `asyncio.wait_for(..., timeout=320.0)` so the server cleans up if the client disappears without a close frame. Also add a WebSocket ping/pong keepalive on the server side every 20 seconds.

---

## Files to Edit

| File | Changes |
|---|---|
| `src-tauri/src/native_dictation.rs` | Remove non-blocking, add SO_KEEPALIVE, add ping heartbeat, add 4-min warning, add error-path audio save, add sound playback |
| `backend/app/main.py` | Add `asyncio.wait_for` timeout, add server-side ping |
| `src-tauri/Cargo.toml` | Add `socket2` crate for SO_KEEPALIVE |

---

## Current Status

- [x] Root cause identified and documented
- [x] WEBSOCKET_FIX.md created
- [ ] `native_dictation.rs` rewritten (Fix 1 + Fix 2 + Fix 3)
- [ ] `backend/app/main.py` updated (Fix 4)
- [ ] `Cargo.toml` updated (`socket2` dependency)
- [ ] `cargo test` → all pass
- [ ] Build new `.deb`
- [ ] Git commit + SPEC.md updated

---

## Sound Design

| Event | Sound | Impl |
|---|---|---|
| Toggle ON (start dictation) | Short soft ding (440 Hz, 80ms, sine, fade out) | `paplay` / `pw-play` with inline WAV |
| Toggle OFF (manual stop) | Same ding, slightly lower (370 Hz, 80ms) | same |
| 4-min warning | Two soft dings (440+440, 100ms gap) | same |
| 5-min auto-stop / done | Triple ding (440+370+330, 80ms gap) | same |

All sounds are synthesized inline in Rust as raw sine-wave PCM WAV bytes → piped to `paplay --raw` or `pw-play` or `aplay`. No external sound files needed. Volume is low (~40% peak), no jarring transients.

---

## Handoff Notes for Next Model

If this session was cut off, resume here:
1. Read this file top to bottom.
2. Check `## Current Status` checkboxes to see what is done.
3. The main file to edit is `src-tauri/src/native_dictation.rs`.
4. Run `cd cripstype && cargo test 2>&1 | tail -20` to verify tests pass.
5. Run `cargo build --release 2>&1 | grep -E "error|warning:" | head -20` to verify build.
6. After passing tests, run `cargo tauri build` and commit.
