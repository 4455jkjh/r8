// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

import androidx.build.gradle.gcpbuildcache.GcpBuildCache;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.gradle.api.Plugin;
import org.gradle.api.initialization.Settings;

/**
 * Configures the local (worktree-shared) and remote GCP Gradle build caches for the root build and
 * included builds.
 *
 * <p>Written in Java rather than Kotlin for fast cold plugin compilation, since this build sets up
 * the remote build cache and therefore cannot itself be cached remotely.
 */
public class R8BuildCacheSettingsPlugin implements Plugin<Settings> {

  @Override
  public void apply(Settings settings) {
    settings.getPluginManager().apply("androidx.build.gradle.gcpbuildcache");
    File repoRoot = computeRepoRoot(settings.getRootDir());
    boolean enableRemote =
        System.getenv("SWARMING_BOT_ID") != null
            || new File("/usr/bin/uplink-helper").exists()
            || new File("/usr/local/bin/uplink-helper").exists();
    boolean pushRemote =
        System.getenv("R8_BOT_COMPILE_ONLY") != null || System.getenv("R8_BOT_SIZE") != null;

    settings.buildCache(
        buildCache -> {
          buildCache.local(local -> local.setDirectory(resolveBuildCacheDir(repoRoot)));
          if (enableRemote) {
            buildCache.remote(
                GcpBuildCache.class,
                remote -> {
                  remote.setProjectId("r8bot-265908");
                  remote.setBucketName("r8-build-cache");
                  remote.setPush(pushRemote);
                });
          }
        });
  }

  private static File computeRepoRoot(File startDir) {
    File current = startDir.toPath().toAbsolutePath().normalize().toFile();
    while (current != null) {
      if (new File(current, "d8_r8").isDirectory()) {
        return current;
      }
      current = current.getParentFile();
    }
    throw new RuntimeException("Could not find repository root from " + startDir);
  }

  private static File resolveBuildCacheDir(File repoRoot) {
    File gitFile = new File(repoRoot, ".git");
    if (gitFile.isFile()) {
      try {
        String gitDirLine = null;
        for (String line : Files.readAllLines(gitFile.toPath(), StandardCharsets.UTF_8)) {
          if (line.startsWith("gitdir:")) {
            gitDirLine = line;
            break;
          }
        }
        if (gitDirLine != null) {
          String gitDirStr = gitDirLine.substring("gitdir:".length()).trim();
          File gitDir = repoRoot.toPath().resolve(gitDirStr).normalize().toFile();
          File commonDirFile = new File(gitDir, "commondir");
          File commonGitDir;
          if (commonDirFile.isFile()) {
            String commonDirStr =
                Files.readString(commonDirFile.toPath(), StandardCharsets.UTF_8).trim();
            commonGitDir = gitDir.toPath().resolve(commonDirStr).normalize().toFile();
          } else {
            File parent = gitDir.getParentFile();
            commonGitDir = parent != null ? parent.getParentFile() : null;
          }
          File mainRepo = commonGitDir != null ? commonGitDir.getParentFile() : null;
          if (mainRepo != null && mainRepo.isDirectory() && !mainRepo.equals(repoRoot)) {
            return new File(mainRepo, ".buildcache");
          }
        }
      } catch (IOException ignored) {
        // Fall through on error
      }
    }
    return new File(repoRoot, ".buildcache");
  }
}
