# Desugaring

Entry points: `src/main/java/com/android/tools/r8/ir/desugar/CfInstructionDesugaringCollection.java`
and `src/main/java/com/android/tools/r8/L8.java`

D8, R8, and L8 rewrite newer Java language and library features for older
Android API levels in these stages:

1. **Upfront class synthesis**: Generate companion classes before instruction
   rewriting with `CfClassSynthesizerDesugaringCollection`
   (`src/main/java/com/android/tools/r8/ir/desugar/CfClassSynthesizerDesugaringCollection.java`).
2. **CF instruction desugaring**: Rewrite bytecode instructions (for example,
   lambdas, default interface methods, records, and backports) in
   `CfInstructionDesugaringCollection`. D8 runs this in
   `PrimaryD8L8IRConverter`; R8 runs it during initial `Enqueuer` tracing.
3. **Post-processing desugaring**: Add bridge methods and follow-up rewrites
   with `CfPostProcessingDesugaringCollection`
   (`src/main/java/com/android/tools/r8/ir/desugar/CfPostProcessingDesugaringCollection.java`).
4. **Backend library desugaring (R8 DEX)**: Run desugared-library retargeting
   and API outlining on `LirCode` in `R8BackendDesugaring`
   (`src/main/java/com/android/tools/r8/ir/desugar/R8BackendDesugaring.java`).
5. **Desugared library compilation (L8)**: Compile the standalone desugared
   library DEX or CF with `L8` (`src/main/java/com/android/tools/r8/L8.java`)
   from `DesugaredLibrarySpecification`
   (`src/main/java/com/android/tools/r8/ir/desugar/desugaredlibrary/DesugaredLibrarySpecification.java`).

All helper classes and methods created during desugaring register through
`SyntheticItems` (`src/main/java/com/android/tools/r8/synthesis/SyntheticItems.java`).
