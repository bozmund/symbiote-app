# Symbiote: fix phone → Konsole messages and the hidden composer, then send pictures (0.9.3)

## Context
Jan reported two problems with the phone app and asked for a new feature:
1. **Messages from the phone don't reach symbiote's Konsole session.** Cause (confirmed):
   pi-bridge marks Konsole-owned chats `streaming = true` for good (`openSession`, bridge.mjs ~l.1047),
   and `scheduleReap` never reaps a streaming session, so the chat's session object lives forever with
   the tmux target it got when the app first opened it. Symbiote was restarted at 14:50 in a new tmux
   session (`symbiote-pi-e0ff952e…`); the bridge still holds the old target (`/healthz`: the Simple Clouds
   chat is held with 0 clients), so `terminal_input` fails with "Konsole session is no longer running".
   Second bug in the same path: `pasteIntoTmux` runs `send-keys -X paste-buffer`, which only works in
   copy mode, so it always falls back to typing the text literally; every newline becomes Enter, so a
   multi-line message arrives as several separate messages.
2. **The typed text is hidden.** The app draws edge-to-edge (`WindowCompat.setDecorFitsSystemWindows(false)`),
   where `adjustResize` no longer resizes the window, and no screen applies IME insets, so the keyboard
   covers the composer.
3. **New: send pictures.** Pi's side is ready: the default model `qwen3.8-27b-q5` runs with a vision
   projector and is declared `input = ["text" "image"]`; Pi 0.84.2 RPC `prompt` / `steer` / `follow_up`
   take `images: [{type:"image", data:<base64>, mimeType}]` (docs/rpc.md, rpc-mode.js); pi-bridge forwards
   `{op:"rpc", cmd}` unchanged (WebSocket limit 64 MB). Konsole chats only take typed text, but Pi's `read`
   tool opens image files and passes them to the model, so for those the bridge stores the picture on mony
   and the app sends its path.

## A. pi-bridge fixes (`packages/pi-bridge/bridge.mjs`) — first, so phone messages work again
- `currentTerminal(s)`: re-reads the registry (`refreshTerminalRecords`) and points `s.terminal` at the
  record for `s.file` when its tmux target changed. Called before `terminal_input`, when a terminal
  snapshot finds the target dead, and when `openSession` reuses an existing session object.
- An existing Konsole session whose Konsole is gone (no registry record, tmux dead) is dropped and the chat
  is opened fresh (it then runs as a bridge chat, as any chat without a Konsole does).
- `scheduleReap` ignores the fake `streaming` flag of Konsole sessions, so they are released 10 minutes after
  the last client leaves (the user's Konsole is never touched; only the bridge's bookkeeping goes).
- `pasteIntoTmux`: `tmux paste-buffer -p -b <buf> -t <target>` (bracketed paste, so newlines stay inside one
  message), then Enter; the literal fallback no longer sends newlines as Enter. Log injections and errors
  (length only, never the text) so failures show in the journal.

## B. pi-bridge image upload (same file)
- `POST /images` (Bearer, same gate as `/audio`): raw body, JPEG / PNG / WebP only (magic bytes), max 15 MB
  (413 above). Saved as `$PI_BRIDGE_STATE_DIR/uploads/<uuid>.<ext>` (dir 0700, file 0600; bridge and symbiote
  both run as jan; `/var/lib/pi-bridge` is already the StateDirectory; the sandbox extension does not limit the
  `read` tool). Returns `{id, path, mimeType, bytes}`; 503 if no state dir.
- `GET /images/<uuid>.<ext>` (Bearer, strict name regex) serves it, for thumbnails in Konsole chats.
- Uploads older than 30 days are deleted at startup and daily. Endpoint list in the header updated.

## C. App (`~/symbiote-app`)
1. **Keyboard**: `Modifier.imePadding()` on the chat screen's root column (`PiChatScreen`) and the Settings
   column, so the composer and fields move above the keyboard.
2. **Picking**: an image button in the composer opens **Photos** (`PickMultipleVisualMedia`, up to 4, no storage
   permission) or **Camera** (`TakePicture` into `cache/camera/` via the existing FileProvider; add
   `<cache-path name="camera" path="camera/"/>` to `res/xml/file_paths.xml`).
3. **Preparing** (new `ImageAttach.kt`): `ImageDecoder`, longest side ≤ 1600 px, JPEG q85 (≈150-400 KB);
   re-encoding drops EXIF, so photo GPS data never leaves the phone. Pure `scaledSize(w, h, max)` for tests.
4. **Composer**: picked pictures show as thumbnails above the field, each with ✕; Send works with pictures and
   no text (message "See the attached image.").
5. **Sending**: bridge chat → the existing rpc command plus `images`; Konsole chat → upload each picture to
   `POST /images`, then `terminal_input` with the text plus one line per picture:
   `[Attached image from Jan's phone, open it with the read tool: /var/lib/pi-bridge/uploads/<id>.jpg]`.
   A failed upload keeps the pictures in the composer and shows the error.
6. **Showing**: `ChatMsg.images`; `ChatBuilder` reads image blocks in user messages (bridge chats) and the
   attachment lines (Konsole chats, hidden from the text). The user bubble shows thumbnails (decoded off the
   main thread, small cache; bridge images fetched with the token); tap for full screen. The echo shows them at once.
7. **Small fixes offered earlier**: the "previous shutdown was not clean" note is skipped after an app update
   (the alive flag records the versionCode); network errors in plain words ("The phone can't reach github.com —
   no internet or DNS; if Tailscale is on, check its DNS settings").
8. Version 0.9.3 (versionCode 12). **Unit tests**: `scaledSize`; attachment line format ↔ parse; `ChatBuilder`
   with base64 images and attachment lines; the crash-note version rule; the friendly-error mapping.

## Limits (stated to Jan)
- Pictures work with the vision models (default `qwen3.8-27b-q5`, dirk, tiel); a text-only model would give
  a Pi error, shown in the app. In Konsole chats symbiote sees the picture when it reads the file.

## Git operations authorized by approving this plan (exactly these)
- nixos-symbiote: one commit (bridge fixes A + image upload B) and push; deploys stay git-free.
- symbiote-app: commit and push to `main` (CI publishes the release), following its `AGENTS.md`.

## Order
1. Bridge A + B → `node --check` → `symbiote-apply` (pi-bridge restarts, which also drops the stale session
   object at once) → checks below → commit + push. Phone → Konsole messages work from here, even on 0.9.2.
2. App C → unit tests + debug build on mony → commit + push → CI → release check (0.9.3 / 12, signer `4a8f7a04…`).
3. Jan installs 0.9.3 (Settings → Check for updates once the phone's DNS works, or the release page).

## Verification
- **Konsole messages**: a throwaway Konsole chat (dummy tmux + registry, as in the last live-entry test):
  open it over the WebSocket, then re-point its registry to a second dummy tmux (a simulated restart) and send
  a two-line `terminal_input`; the second pane must receive both lines as one paste (checked with
  `capture-pane`), and the bridge must answer `injected` (and log it). After the test client leaves, `/healthz`
  shows the throwaway chat until the 10-minute idle timer releases it, then no longer; the dummy tmux sessions
  are still alive (the bridge never kills a Konsole). Symbiote itself is not touched.
- **Image endpoints (curl)**: JPEG upload → 200 + path; `GET` returns the same bytes (sha256); no token → 401;
  text file → 415; 16 MB → 413; `../` name → 404; file mode 0600.
- **Vision end to end**: one short bridge chat sends a generated picture (red square with "TEST") and asks what it
  shows; the reply must mention red / TEST; the chat file is deleted afterwards (may wait briefly for symbiote's GPU use).
- **App**: unit tests locally and in CI; release title/notes/asset carry 0.9.3 (12); signer unchanged.
- **Phone (Jan)**: typing stays visible above the keyboard; a message to symbiote's Konsole chat arrives (multi-line
  as one message); pictures from Photos and Camera in a bridge chat and in the Konsole chat, thumbnails shown,
  symbiote describes them.
