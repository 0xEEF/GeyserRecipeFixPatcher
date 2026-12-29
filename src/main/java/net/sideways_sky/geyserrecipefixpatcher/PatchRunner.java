package net.sideways_sky.geyserrecipefixpatcher;

import net.sideways_sky.geyserrecipefixpatcher.net.ModrinthClient;
import net.sideways_sky.geyserrecipefixpatcher.transform.JarPatcher;
import net.sideways_sky.geyserrecipefixpatcher.util.PatchState;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;

public final class PatchRunner {

    private final JavaPlugin plugin;
    private final ModrinthClient modrinth = new ModrinthClient();
    private final JarPatcher jarPatcher = new JarPatcher();
    private final PatchState state;

    public PatchRunner(JavaPlugin plugin) throws IOException {
        this.plugin = plugin;
        this.state = new PatchState(plugin.getDataFolder().toPath());
    }

    public enum Result {UP_TO_DATE, ACTION_REQUIRED, INSTALLED_FIRST_RUN, STAGED_RESTART_REQUIRED, ALLOWLIST_BLOCKED, FAILED}

    /**
     * Runs the check -> (optionally) download -> patch -> install flow.
     *
     * Modrinth's rules require informed consent from the user before ANY
     * file download, including project updates, so this method never
     * downloads anything unless {@code allowDownload} is true - which the
     * plugin only passes after an admin with geyserrecipefixpatcher.admin
     * has explicitly run /grfpatcher update. With allowDownload=false the
     * run is metadata-only: it queries Modrinth, reports what is missing or
     * out of date and which command would approve the download, then returns
     * {@link Result#ACTION_REQUIRED}.
     *
     * Re-patches whenever EITHER the upstream GeyserRecipeFix version or
     * GeyserRecipeFixPatcher's own version (i.e. its patch logic) has changed
     * since the last successful patch - so upgrading this plugin always
     * re-applies the current patches, even if upstream hasn't moved.
     */
    public Result run(Consumer<String> log, boolean allowDownload) {
        FileConfiguration cfg = plugin.getConfig();
        String projectSlug = cfg.getString("modrinth-project", "geyser-recipe-fix");
        List<String> allowlist = cfg.getStringList("allowed-versions");

        try {
            String installed = state.installedVersion();
            String installedPatcherVersion = state.installedPatcherVersion();
            String currentPatcherVersion = plugin.getPluginMeta().getVersion();

            Path pluginsDir = plugin.getDataFolder().toPath().getParent();
            Path installedJar = pluginsDir.resolve("GeyserRecipeFix.jar");
            boolean jarMissing = !Files.exists(installedJar);

            ModrinthClient.ReleaseInfo latest = modrinth.fetchLatest(projectSlug);
            log.accept("Latest upstream release on Modrinth: " + latest.versionNumber() + " (" + latest.fileName() + ")");

            boolean upstreamChanged = !latest.versionNumber().equals(installed);
            boolean patcherChanged = !currentPatcherVersion.equals(installedPatcherVersion);

            if (!upstreamChanged && !patcherChanged && !jarMissing) {
                log.accept("Already up to date (GeyserRecipeFix v" + installed + ", patched by GeyserRecipeFixPatcher v"
                        + installedPatcherVersion + "). Nothing to do.");
                return Result.UP_TO_DATE;
            }

            ModrinthClient.ReleaseInfo target;
            if (jarMissing && installed != null && !upstreamChanged) {
                // The jar was removed out from under us (state still says a
                // version is installed) - re-fetch the pinned version rather
                // than silently moving to latest.
                log.accept("plugins/GeyserRecipeFix.jar is missing from the plugins folder (state says v"
                        + installed + " was installed) - it needs to be (re)installed.");
                target = modrinth.fetchByVersionNumber(projectSlug, installed)
                        .orElseThrow(() -> new IOException(
                                "v" + installed + " is no longer listed on Modrinth, so it can't be re-installed. "
                                + "Clear allowed-versions in config.yml (or add a currently-listed version), "
                                + "then run /grfpatcher update to install the latest version instead."));
            } else if (installed != null && !upstreamChanged && patcherChanged) {
                // Same upstream version, but our own patch logic moved -
                // re-patch the version that's already pinned instead of
                // moving to latest (which hasn't changed anyway).
                log.accept("GeyserRecipeFixPatcher was updated (v" + installedPatcherVersion + " -> v"
                        + currentPatcherVersion + ") - v" + installed
                        + " needs re-patching with the current patch logic.");
                target = modrinth.fetchByVersionNumber(projectSlug, installed)
                        .orElseThrow(() -> new IOException(
                                "v" + installed + " is no longer listed on Modrinth, so it can't be re-patched. "
                                + "Run /grfpatcher update to install the latest version instead, or add a "
                                + "currently-listed version to allowed-versions."));
            } else {
                target = latest;
                if (installed == null) {
                    log.accept("GeyserRecipeFix is not installed yet.");
                } else if (jarMissing) {
                    log.accept("plugins/GeyserRecipeFix.jar is missing, and v" + latest.versionNumber()
                            + " is the latest available (state last recorded v" + installed + ").");
                } else {
                    log.accept("GeyserRecipeFix v" + target.versionNumber() + " is available (installed: v" + installed + ").");
                }
            }

            if (!allowlist.isEmpty() && !allowlist.contains(target.versionNumber())) {
                log.accept("Version " + target.versionNumber() + " is not in allowed-versions in config.yml - skipping. "
                        + "Add it there once you've verified it works.");
                return Result.ALLOWLIST_BLOCKED;
            }

            if (!allowDownload) {
                // Modrinth's rules: every file download needs the user's
                // informed consent first. This branch is metadata-only by
                // design - report exactly what a download would fetch and
                // which command constitutes approval, then stop.
                log.accept("Nothing was downloaded: Modrinth's rules require your informed consent before this "
                        + "plugin downloads any file. To download v" + target.versionNumber() + " (" + target.fileName()
                        + ") from Modrinth, apply the patches and install it, run: /grfpatcher update");
                return Result.ACTION_REQUIRED;
            }

            Path work = plugin.getDataFolder().toPath().resolve("work");
            Files.createDirectories(work);
            Path downloaded = work.resolve(target.fileName());
            log.accept("Downloading " + target.fileName() + " (GeyserRecipeFix v" + target.versionNumber()
                    + ") from Modrinth...");
            modrinth.download(target.downloadUrl(), downloaded);

            boolean firstInstall = !Files.exists(installedJar);

            log.accept("Applying local patches...");
            jarPatcher.patch(downloaded, installedJar, getClass().getClassLoader());
            if (jarPatcher.lastCompatRewrites() > 0) {
                log.accept("Redirected " + jarPatcher.lastCompatRewrites()
                        + " Paper-specific call(s) that newer Paper versions removed or locked down.");
            }

            state.setInstalledVersion(target.versionNumber());
            state.setInstalledPatcherVersion(currentPatcherVersion);
            Files.deleteIfExists(downloaded);

            if (firstInstall) {
                log.accept("Installed GeyserRecipeFix v" + target.versionNumber() + " (patcher v" + currentPatcherVersion
                        + ") to plugins/GeyserRecipeFix.jar. Restart the server to load it.");
                return Result.INSTALLED_FIRST_RUN;
            } else {
                log.accept("Updated GeyserRecipeFix to v" + target.versionNumber() + " (patcher v" + currentPatcherVersion
                        + "). Restart the server to apply it.");
                return Result.STAGED_RESTART_REQUIRED;
            }

        } catch (JarPatcher.UnsupportedUpstreamVersionException e) {
            log.accept("Patch NOT applied: " + e.getMessage());
            return Result.FAILED;
        } catch (Exception e) {
            log.accept("Patch run failed: " + e);
            return Result.FAILED;
        }
    }

    public PatchState state() {
        return state;
    }
}
