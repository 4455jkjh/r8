// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

import androidx.build.gradle.gcpbuildcache.GcpBuildCache
import java.io.File
import javax.inject.Inject
import org.gradle.api.Plugin
import org.gradle.api.flow.FlowScope
import org.gradle.api.initialization.Settings
import org.gradle.kotlin.dsl.apply

public abstract class R8SettingsPlugin : Plugin<Settings> {
  @Inject public abstract fun getFlowScope(): FlowScope

  override fun apply(settings: Settings) {
    settings.apply(plugin = "androidx.build.gradle.gcpbuildcache")
    fun enableBuildCache() {
      settings.buildCache {
        remote(GcpBuildCache::class.java) {
          projectId = "r8bot-265908"
          bucketName = "r8-build-cache"
          isPush =
            System.getenv().containsKey("R8_BOT_COMPILE_ONLY") ||
              System.getenv().containsKey("R8_BOT_SIZE")
        }
      }
    }
    if (System.getenv("SWARMING_BOT_ID") != null) {
      enableBuildCache()
    } else {
      val uplinkLinux = File("/usr/bin/uplink-helper")
      val uplinkMac = File("/usr/local/bin/uplink-helper")
      if (uplinkLinux.exists() || uplinkMac.exists()) {
        // We are on a Google machine, enable remote cache automatically
        enableBuildCache()
      }
    }

    // Set up task tracing to write perfetto traces to root/build/tracing
    getFlowScope().always(TracingServiceCloseAction::class.java) {}
    val traceDir = File(settings.rootDir, "build/tracing")
    settings.gradle.lifecycle.beforeProject {
      val tracingService =
        gradle.sharedServices.registerIfAbsent(
          "tracingBuildService",
          TracingBuildService::class.java,
        ) {
          parameters.traceDir.set(traceDir)
        }
      tasks.configureEach {
        usesService(tracingService)
        doFirst { tracingService.get().beginSection(path) }
        doLast { tracingService.get().endSection() }
      }
    }
  }
}
