# Tunify Desktop (Windows)

This is a separate Windows desktop client. The original Android app in `app/` is intentionally left unchanged.

## Run in development

Install Node.js 20.19+ (or 22.12+) and run from this folder:

```bash
npm install
npm run desktop:dev
```

The UI can also be previewed in a browser with `npm run dev`; browser preview supports choosing files, while folder scanning and the native Windows shell require Electron.

## Create a Windows installer

On a Windows machine, from this folder:

```bash
npm install
npm run dist:win
```

The NSIS installer is written to `release/`. It installs a desktop shortcut and registers Tunify as an app that can open the media extensions listed in `package.json`.

The GitHub Actions workflow `.github/workflows/build-windows-desktop.yml` builds this installer on every push to the project branch and uploads the `Tunify-Windows-Setup` artifact (a ZIP containing the `.exe`).

## Desktop edition contents

- Import multiple audio or video files, or scan a folder (including subfolders).
- Local music/video library, search, favorites, playlists, playback queue, repeat/shuffle, seek, volume, keyboard shortcuts, and video fullscreen.
- Library and playlist settings are kept on that computer; selected media files are not uploaded.

This first Windows client ports the everyday local playback workflow. Cloud sign-in/sync, social features, lyrics, AI recommendations, online music search/streaming, and Android-only widgets/services are not included in this desktop target yet. They need separate desktop/web service integration and cannot be inherited from Android-specific SDKs automatically.

Video and audio playback ultimately depends on the codecs supported by Windows' Chromium media pipeline. Some files may need conversion to a Windows-friendly codec/container.
