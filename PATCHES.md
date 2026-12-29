# Exact list of patches applied

Targets **Geyser Recipe Fix 1.6** and newer. Applied by
`transform/MainClassTransformer.java` and
`transform/PaperEventsTransformer.java`, directly to the compiled classes
inside the jar downloaded from Modrinth. Nothing below reproduces any of
the original method bodies - each edit is either a one-line allocation
swap, an access-flag tweak, or a redirect to a small helper class that
ships with this project (see the "New classes added" list below).

Geyser Recipe Fix **1.6 absorbed two of this project's older patches**
(see the bottom of this file), so the list below is smaller than it once
was. Builds older than 1.6 are refused outright rather than patched with
the old, now-removed rules.

## `Geyser_Recipe_Fix.class`

| # | Where | Change |
|---|-------|--------|
| 1 | `onEnable()`, right after `logger = getLogger();` | Inserts one call: `FoliaRuntimeSupport.onEnable()`. That helper (shipped with this plugin, not upstream) detects Folia via a harmless `Class.forName` check and logs which scheduler mode is active. Nothing else in `onEnable()` is touched. |

Additionally, the static initializer is *inspected* (never modified): if
it still allocates `openMenus` as a plain `HashMap`, the build predates
1.6 and the whole patch run fails loudly - 1.6 allocates a
`ConcurrentHashMap` itself, which is what makes it Folia-safe.

## `PaperEvents.class`

| # | Where | Change |
|---|-------|--------|
| 1 | `forwardSkips` field | Access flag widened from `private` to package-private, so our injected `FoliaAnvilBridge` class (deliberately placed in the same package, `net.sideways_sky.geyserrecipefix.events`) can read/write the same field instance the rest of the class already checks. Type and semantics unchanged. |
| 2 | static initializer | `new HashSet<>()` -> `ConcurrentHashMap.newKeySet()` for `forwardSkips`. Both leave one `Set` reference on the stack, so nothing else in the initializer changes. |
| 3 | `openForward(HumanEntity)` | Entire body replaced with a single call: `FoliaAnvilBridge.openForward(player)`. Method name, descriptor, and access are untouched, so the existing (unmodified) caller elsewhere in the jar keeps resolving it exactly as before. The original body scheduled through the legacy `BukkitScheduler`, which Folia refuses to run; the replacement runs the same close/wait-one-tick/open flow on the player's own entity scheduler. |

Everything else in the class - including 1.6's new `onQuit` and
`onPrepareAnvil` handlers - passes through byte-for-byte unchanged.

## `plugin.yml`

Adds one line, `folia-supported: true`, if not already present.

## `AnvilSim.class`

No patches anymore. 1.6 fixed the custom-name-reset bug (upstream issue
[#19](https://github.com/AnsonEyre/Geyser-Recipe-Fix/issues/19), "Enchanting
items reset the item name") itself, via a new `AnvilSim.syncRenameText()`
called from a `PrepareAnvilEvent` handler - the same idea this project's
older `AnvilRenameFix` patch used (tell the menu the rename text is the
input item's current name so vanilla keeps it), implemented upstream. The
`setCost` wrapping and `AnvilRenameFix` helper were therefore removed.

The only change that still touches `AnvilSim` is the generic
Paper-compat redirect below (its `setCost` reads
`ServerPlayer.containerSynchronizer` directly).

## Every class in the jar: Paper-compat redirects

A final generic pass (`PaperCompatTransformer`) runs over every `.class` in
the downloaded jar and redirects a Paper-specific thing that newer Paper
versions removed or locked down into a same-shaped method in the injected
`PaperCompat` class. It is a pure call-site swap with an identical stack
effect; no method bodies are copied or reproduced.

| Old reference in upstream's bytecode | Replaced by | Why |
|---|---|---|
| `GETFIELD ServerPlayer.containerSynchronizer` | `PaperCompat.containerSynchronizer(player)` (reads the field reflectively) | A private vanilla field that Paper exposed through an access transformer; reading it reflectively works whether or not that still exists. |

The pass first does a cheap byte search for the field name so classes that
can't contain it are never parsed. The patcher logs how many redirects it
applied.

(An earlier version also redirected `ItemStack.fromBukkitCopy` - a
Paper-added method gone on Paper 26.3, where it caused
`NoSuchMethodError`. Geyser Recipe Fix 1.6 stopped calling it - it uses
`CraftItemStack.asNMSCopy` directly - so that redirect was removed.)

## New classes added to the jar (not upstream's - see `src/main/java/net/sideways_sky/geyserrecipefix/`)

- `net/sideways_sky/geyserrecipefix/FoliaRuntimeSupport.class` - Folia
  detection + startup log line.
- `net/sideways_sky/geyserrecipefix/events/FoliaAnvilBridge.class` -
  Folia-safe replacement for the old "close inventory, wait a tick, open
  the real anvil" flow, run through the player's entity scheduler (region
  thread on Folia, main thread on Paper). The legacy BukkitScheduler is not
  used anywhere, since Folia throws for it.
- `net/sideways_sky/geyserrecipefix/PaperCompat.class` - the stable
  replacements the Paper-compat redirects above point at.

## Compile-only stand-ins (never packaged)

Two tiny classes (`Geyser_Recipe_Fix` and `PaperEvents` under
`src/main/java/net/sideways_sky/geyserrecipefix/`) reproducing only a
handful of field *declarations* (name + type, not any logic) so the helper
classes above compile against the exact name/descriptor the real classes
use, and therefore link correctly against the genuine downloaded classes at
runtime. They're ordinary members of the `main` source set (see the build
layout note below for why), and are kept out of the shipped jar the same
way the real helper classes are.

## Build layout note

All of `FoliaRuntimeSupport`, `FoliaAnvilBridge`, `PaperCompat`, and the
two compile-only stand-ins above are ordinary classes in the `main`
source set. That's the only way found to reliably get paperweight's
Mojang-mapped NMS classpath (needed for e.g. `ServerPlayer`,
`AbstractContainerMenu`) applied to them - a separate custom source set
doesn't reliably pick it up, even when the dev bundle dependency is added
directly to its own `compileOnly` configuration; this was tried twice (once
for an `injected` source set, once for a `stubs` source set) and failed the
same way both times. After compiling, `build.gradle`'s
`bundleInjectedClasses` task copies just the three real helper `.class`
files into `resources/main/injected/`, which is what `JarPatcher` actually
reads and splices into the target jar. `shadowJar` then excludes the whole
`net/sideways_sky/geyserrecipefix/**` path from the shipped plugin jar -
covering the helper classes' own path *and* the stand-ins - so none of it
ever exists as directly loadable classes on GeyserRecipeFixPatcher's own
runtime classpath; only the `injected/` byte copies do, and those are only
ever read, never loaded, by our own plugin.

## Server-version support (26.1 - 26.4)

The build compiles against the **oldest** supported server line
(`paperDevBundle("26.1.2.build.+")`, the default in `build.gradle`), so
nothing shipped can reference an API newer than 26.1. Compatibility with
each newer line is verified by recompiling the same sources against its
dev bundle:

```
./gradlew compileJava -PpaperBundle=26.2.build.+
./gradlew compileJava -PpaperBundle=26.3.build.+
./gradlew compileJava -PpaperBundle=26.4.1.build.+
```

The version-specific risk is concentrated in the injected helpers' few
NMS/CraftBukkit calls (`AnvilMenu` constructor, `ServerPlayer.openMenu`,
`CraftPlayer.getHandle`, the reflective `containerSynchronizer` read) and
in the patcher's own Paper API usage (async scheduler, plugin metadata),
all of which are stable across 26.1-26.4 and compile clean against every
line above.