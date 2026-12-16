# Resource Shrinking

Entry point: `src/main/java/com/android/tools/r8/resourceshrinker/ResourceWriter.java`

R8 removes unused Android resources in two modes:

1. **Optimized resource shrinking** (joint with code shrinking):
   - `ResourceShrinkerEnqueuerExtension`
     (`src/main/java/com/android/tools/r8/shaking/ResourceShrinkerEnqueuerExtension.java`)
     runs inside `Enqueuer` tree shaking.
   - `ProtoResourcesGraphBuilder`
     (`src/main/java/com/android/tools/r8/resourceshrinker/graph/ProtoResourcesGraphBuilder.java`)
     builds the resource reference graph from proto resources and XML.
   - Code tracing marks referenced resources live in `ResourceShrinkerState`
     (`src/main/java/com/android/tools/r8/resourceshrinker/ResourceShrinkerState.java`).
     Live XML resources keep referenced code classes and methods.
   - `ResourceWriter` shrinks `ResourceShrinkerModel`
     (`src/main/java/com/android/tools/r8/resourceshrinker/ResourceShrinkerModel.java`)
     and writes the filtered resources.
2. **Legacy resource shrinking** (post-code shrinking):
   - `ResourceWriter` runs `LegacyResourceShrinker`
     (`src/main/java/com/android/tools/r8/resourceshrinker/usages/LegacyResourceShrinker.java`)
     after R8 finishes code shrinking.
   - `DexUsageRecorder`
     (`src/main/java/com/android/tools/r8/resourceshrinker/usages/DexUsageRecorder.java`)
     and `ResourceShrinker` (`src/main/java/com/android/tools/r8/ResourceShrinker.java`)
     scan final DEX output for resource IDs, then remove unreachable resources.
