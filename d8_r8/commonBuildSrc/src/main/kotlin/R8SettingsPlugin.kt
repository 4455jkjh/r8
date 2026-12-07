// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.

import java.io.File
import javax.inject.Inject
import org.gradle.api.Plugin
import org.gradle.api.flow.FlowScope
import org.gradle.api.initialization.Settings

public abstract class R8SettingsPlugin : Plugin<Settings> {
  @Inject public abstract fun getFlowScope(): FlowScope

  override fun apply(settings: Settings) {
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
