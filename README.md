# Omo Code

Touch-first Android AI coding workspace built with Kotlin + Jetpack Compose.

## Features

- **Chat / Plan / Agent modes** with multi-provider API key pooling, Free Model mode, local workspaces, file editor, and built-in Ubuntu 24.04 PRoot terminal.
- **OpenCode tab** — custom Compose chat UI backed by a real `opencode serve` v2 HTTP API (SSE streaming, models, agents, tool status, auto-approved permissions) running inside the built-in PRoot environment.
- **VS Code tab** — `code-server` running inside PRoot and shown in a native WebView, working on the same active workspace mounted at `/workspace`.
- **One-tap runtime** — first run downloads a prebuilt arm64 Ubuntu 24.04 rootfs (Node 24, OpenCode v2, code-server, Python 3, git, build tools) from this repository's `rootfs-latest` release and extracts it into app storage.

## Downloads

- **Latest debug APK:** https://github.com/khalidwakid95-design/Omo-Code-/releases/download/apk-latest/omo-code-debug.apk
- **Runtime rootfs (auto-downloaded by the app):** https://github.com/khalidwakid95-design/Omo-Code-/releases/download/rootfs-latest/rootfs-arm64.tar.gz
- **GitHub Actions:** https://github.com/khalidwakid95-design/Omo-Code-/actions

## First run

1. Install the APK (allow install from unknown sources).
2. Open the **OpenCode** or **VS Code** tab → **Setup** → **Download Runtime & Start Servers**.
   - Needs roughly 600 MB download plus ~2 GB extracted free space. Keep the app open until extraction finishes.
3. In **OpenCode → Setup**, paste your `opencode.json` config (providers/models) and hit **Save Config**, then **Stop Servers** → **Start Servers**.
4. Use **OpenCode** tab for chat and **VS Code** tab for the full editor. Both work on the currently active Omo Code workspace (`/workspace` inside the guest).

Example minimal `opencode.json` for an OpenAI-compatible provider:

```json
{
  "$schema": "https://opencode.ai/config.json",
  "providers": {
    "my-provider": {
      "name": "My Provider",
      "package": "@opencode/ai/providers/openai-compatible",
      "settings": {
        "apiKey": "YOUR_API_KEY",
        "baseURL": "https://your-endpoint/v1"
      },
      "models": {
        "my-model": { "name": "My Model" }
      }
    }
  }
}
```

## Build from source

- `.github/workflows/rootfs.yml` builds the arm64 rootfs with QEMU and publishes it to the rolling `rootfs-latest` release.
- `.github/workflows/android.yml` builds the debug APK on GitHub Actions and publishes it to `apk-latest` (main) or the pushed version tag.
- Rootfs definition: `docker/rootfs/Dockerfile`.

## Notes

- The built-in runtime uses Android's bundled `libproot.so` / loader from `app/src/main/jniLibs` (arm64-v8a recommended; 32-bit `armeabi-v7a` falls back to a base Ubuntu rootfs without OpenCode/code-server).
- OpenCode API server listens on `127.0.0.1:4096` with Basic auth (`opencode:<random per-install password>`); `code-server` listens on `127.0.0.1:8080` (local-only, `--auth none`).
- A foreground service (`IdeService`) keeps both servers alive while the app is in the background.
