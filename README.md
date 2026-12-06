# Rice & Shine 🍚

No flame? No problem. A minimalist cooking app for dorm life — recipes that only need a **rice cooker, kettle, microwave, or nothing at all**.

**Download APK:** https://github.com/rentschlerm/rice-and-shine/releases/latest/download/RiceAndShine.apk

- 20 budget recipes (₱25–₱110) — arroz caldo, chicken rice, sardines misua, mug cake, mango float…
- Step-by-step cook mode with built-in timers, vibration and swipe navigation (screen stays on while cooking)
- "My Stash": tick what you have, see what you can make and what's missing
- Save favourites, count meals cooked — all offline

Every push to `main` rebuilds the APK via GitHub Actions and updates the `latest` release.

## Updates
The app updates itself:
- **Recipes & design** (`app/src/main/assets`): bump `"web"` in `version.json`. The app downloads the new files in the background and offers a one-tap refresh. If an update fails to load, it falls back to the built-in copy.
- **Native changes** (Java / manifest): bump `"native"` in `version.json`. The app shows an *Update* button that installs the new APK in-app.

Builds are signed with the committed `app/release.keystore` so each new APK installs over the old one and keeps saved data.
