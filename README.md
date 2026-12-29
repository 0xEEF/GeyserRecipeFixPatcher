# GeyserRecipeFixPatcher

A small Paper/Folia plugin that installs [Geyser Recipe Fix](https://modrinth.com/plugin/geyser-recipe-fix)
with local Folia-support patches applied, without redistributing any of the
original plugin's code.

## WARNING: Made with AI (cuz idk how to use Java)
## PLEASE SUPPORT [THE ORIGINAL DEVELOPER](https://github.com/AnsonEyre)

I am a random dev, and you should really not trust random stuff you find on the Internet. Take a look at the source code which is only a few hundred lines long. (click on the GitHub "view source" link on the side). And if you prefer, compile the project yourself with `gradle clean shadowJar` (requires a Java 25 JDK and Gradle).

## What it actually does, on your own server

1. On startup (or whenever you run `/grfpatcher check`), asks **Modrinth**
   (the author's own official distribution channel) what the latest published
   build of Geyser Recipe Fix is. This is a **metadata query only - it never
   downloads a file**, and it tells you in the console if something is missing
   or out of date, plus the exact command that would approve fetching it.
2. When you run `/grfpatcher update` - your explicit, informed consent - it
   downloads the official build fresh from Modrinth. This is deliberate:
   Modrinth's rules state *"Ensure that all file downloads, including project
   updates, require informed consent from the user before being initiated"*,
   so nothing is ever fetched automatically, not even with an `auto-update`
   option (the old one was removed).
3. Applies a small set of targeted bytecode edits directly to the class files
   that need them (see `PATCHES.md` for the exact list). These edits never
   reproduce the original author's method bodies - they replace one
   scheduler-unsafe method with a Folia-safe equivalent shipped with **this**
   plugin, widen one field's access, swap one collection allocation for a
   thread-safe equivalent, and redirect one call site to a small helper class.
4. Writes the result to `plugins/GeyserRecipeFix.jar` and asks you to
   restart the server once, exactly like installing a normal plugin update.

**This repository never contains, bundles, or distributes any of
`Geyser Recipe Fix`'s code.** The only copy of that code that ever exists is
the one downloaded straight from Modrinth onto your own server, which you
then locally and momentarily transform before running it - the same basic
idea as a ROM/game patch (`.bps`/`.xdelta`) or a Linux distro's source
patch: ship the delta, not the copyrighted base.

## Why this exists

Geyser Recipe Fix is © Sideways-Sky, all rights reserved, with no OSS
license attached. The author hasn't responded to a request to add one. This
patcher exists so a set of Folia-compatibility fixes can reach users of that
plugin without redistributing the author's copyrighted code - it fetches
the real thing from the real place, and only ships the *diff*.

**This is not a substitute for legal advice**, and it's a materially
different (lower) risk profile than distributing a patched jar yourself,
but it isn't risk-zero: default copyright also covers the right to prepare
derivative works, not just to redistribute copies. If the author ever
responds, upstreaming these fixes directly (see `PATCHES.md` for the exact
diff) would be the cleanest outcome for everyone.

## Setup

1. Install [PacketEvents](https://modrinth.com/plugin/packetevents) and
   Geyser and/or Floodgate, same as Geyser Recipe Fix normally requires.
2. Build this project (see "Building from source" below), then drop
   `build/libs/GeyserRecipeFixPatcher-<version>.jar` into your `plugins/`
   folder. (Do **not** manually download/place GeyserRecipeFix.jar
   yourself - this plugin manages that file.)
3. Start the server once. GeyserRecipeFixPatcher will check Modrinth
   (metadata only - no download) and log that GeyserRecipeFix is missing.
4. Run `/grfpatcher update` to approve the download. It downloads, patches,
   and installs `plugins/GeyserRecipeFix.jar`, then tells you to restart.
5. Restart. Geyser Recipe Fix now runs, patched, as a normal plugin -
   GeyserRecipeFixPatcher doesn't need to do anything else until you choose
   to update (startup checks will tell you when a new upstream release
   appears; they never download anything by themselves).

### Config (`plugins/GeyserRecipeFixPatcher/config.yml`)

- `allowed-versions`: leave empty to install Modrinth's latest whenever you
  run `/grfpatcher update`, or list specific version numbers you've verified,
  so nothing changes unexpectedly.
- `check-on-startup`: query Modrinth on every server start and log what (if
  anything) is waiting for a `/grfpatcher update`. Metadata only - no files
  are ever downloaded automatically.
- (The old `auto-update` option was **removed** in 1.3.0: blanket automatic
  downloads don't satisfy Modrinth's informed-consent rule. If your config
  still has the key, the plugin logs a note about it on startup.)

### Commands

- `/grfpatcher status` - shows the currently installed upstream version.
- `/grfpatcher check` - queries Modrinth and reports what's available or
  missing. **Downloads nothing.**
- `/grfpatcher update` - queries Modrinth, then downloads the target build,
  applies the patches, and installs it. Running this command as an admin is
  the explicit consent Modrinth's rules require before any download.

Permission: `geyserrecipefixpatcher.admin` (defaults to ops).

## Verifying the patch actually applied

Every patch run checks that each edit it made actually matched something in
the downloaded jar (see `JarPatcher.UnsupportedUpstreamVersionException`).
If upstream ever changes the structure these patches target - or serves a
build older than 1.6 - the run fails loudly in the console/log instead of
silently installing a broken jar - watch for a GeyserRecipeFixPatcher update
in that case.

## Building from source

Requires **JDK 25** (Minecraft 26.x needs Java 25, and the 26.x dev bundle is
Java 25 bytecode), Gradle 9+, and internet access to Maven Central,
repo.papermc.io and the Gradle plugin portal (for the Paper API / Mojang-mapped
NMS dev bundle used only to compile the small helper classes that get
injected - see `PATCHES.md`).

```
gradle clean shadowJar
```

The output is `build/libs/GeyserRecipeFixPatcher-<version>.jar`.

### Supported versions

Targets **Geyser Recipe Fix 1.6+** and supports **Paper and Folia 26.1
through 26.4** (Java 25). The build compiles against the oldest supported
line (26.1.2 dev bundle) so nothing shipped can reference a newer API, and
the same sources are recompiled against the 26.2, 26.3 and 26.4 dev bundles
as a compatibility check (see `PATCHES.md` for the exact commands).
`plugin.yml` declares `api-version: '26.1'` and `folia-supported: true`.
PacketEvents and Geyser must of course be builds that support the same
Minecraft version.

Geyser Recipe Fix **1.6 fixed some of the issues this patcher used to
patch itself** (thread-safe menu tracking, and the anvil custom-name reset,
upstream issue #19), so those patches were removed - the patcher now only
applies what upstream still lacks (Folia-safe `openForward` scheduling,
thread-safe `forwardSkips`, the `folia-supported` flag, and the
Paper-26.3-compat redirect for the locked-down `containerSynchronizer`
field). Builds older than 1.6 are detected and refused with a clear error
instead of being patched with stale rules.

### Updating the patcher

Bump `version` in `build.gradle` whenever the patch logic changes (the version
is what triggers an automatic re-patch - see "Re-patching").

This project was written and reviewed carefully, but hasn't been build- and
run-tested against a live Paper/Folia server in the environment it was
authored in. Test it on a dev server before relying on it in production,
and please open an issue with the console output if the compatibility
check ever fails.
