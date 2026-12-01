// Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
// for details. All rights reserved. Use of this source code is governed by a
// BSD-style license that can be found in the LICENSE file.
package com.android.tools.r8.compose;

import static com.android.tools.r8.utils.codeinspector.Matchers.isPresent;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.Assert.assertFalse;

import com.android.tools.r8.NeverClassInline;
import com.android.tools.r8.NeverInline;
import com.android.tools.r8.TestBase;
import com.android.tools.r8.TestParameters;
import com.android.tools.r8.TestParametersCollection;
import com.android.tools.r8.utils.codeinspector.ClassSubject;
import com.android.tools.r8.utils.codeinspector.FieldSubject;
import com.google.common.collect.ImmutableList;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Objects;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameter;
import org.junit.runners.Parameterized.Parameters;

// Regression test for b/591918454.
@RunWith(Parameterized.class)
public class ComposableChangedFlagsRecompositionSlotShiftTest extends TestBase {

  private static final String COMPOSABLE_DESCRIPTOR = "Landroidx/compose/runtime/Composable;";
  private static final String RECOMPOSE_SCOPE_IMPL_KT_DESCRIPTOR =
      "Landroidx/compose/runtime/RecomposeScopeImplKt;";

  @Parameter(0)
  public TestParameters parameters;

  @Parameters(name = "{0}")
  public static TestParametersCollection data() {
    return getTestParameters().withAllRuntimesAndApiLevels().build();
  }

  @Test
  public void testJvm() throws Exception {
    parameters.assumeJvmTestParameters();
    testForJvm(parameters)
        .addProgramClasses(getProgramClasses())
        .addProgramClassFileData(getProgramClassFileData())
        .run(parameters.getRuntime(), Main.class)
        .assertSuccessWithOutputLines("stats_title", "stats_title", "OK");
  }

  @Test
  public void testR8() throws Exception {
    testForR8(parameters)
        .addProgramClasses(getProgramClasses())
        .addProgramClassFileData(getProgramClassFileData())
        .addKeepMainRule(Main.class)
        .enableInliningAnnotations()
        .enableNeverClassInliningAnnotations()
        .compile()
        .inspect(
            inspector -> {
              ClassSubject restartLambdaClass = inspector.clazz(RestartLambda.class);
              assertThat(restartLambdaClass, isPresent());
              FieldSubject changedField = restartLambdaClass.uniqueFieldWithOriginalName("changed");
              assertThat(changedField, isPresent());
              assertFalse(
                  "Expected changed field not to be narrowed to byte",
                  changedField.getField().getType().isByteType());
            })
        .run(parameters.getRuntime(), Main.class)
        .assertSuccessWithOutputLines("stats_title", "stats_title", "OK");
  }

  private static Collection<Class<?>> getProgramClasses() {
    return ImmutableList.of(
        Composer.class,
        Function0.class,
        EmptyStringFunction.class,
        NoOpFunction.class,
        CloseFunction.class,
        StringResource.class,
        Pages.class,
        ScreenState.class,
        PaddingValues.class);
  }

  private static Collection<byte[]> getProgramClassFileData() throws Exception {
    String oldRecomposeDescriptor = descriptor(RecomposeScopeImplKt.class);
    return ImmutableList.of(
        transformer(Composable.class)
            .removeInnerClasses()
            .setClassDescriptor(COMPOSABLE_DESCRIPTOR)
            .transform(),
        transformer(RecomposeScopeImplKt.class)
            .removeInnerClasses()
            .setClassDescriptor(RECOMPOSE_SCOPE_IMPL_KT_DESCRIPTOR)
            .transform(),
        transformer(RestartLambda.class)
            .removeInnerClasses()
            .replaceClassDescriptorInMethodInstructions(
                oldRecomposeDescriptor, RECOMPOSE_SCOPE_IMPL_KT_DESCRIPTOR)
            .transform(),
        transformer(Main.class)
            .removeInnerClasses()
            .replaceClassDescriptorInAnnotations(
                descriptor(Composable.class), COMPOSABLE_DESCRIPTOR)
            .replaceClassDescriptorInMethodInstructions(
                oldRecomposeDescriptor, RECOMPOSE_SCOPE_IMPL_KT_DESCRIPTOR)
            .transform());
  }

  public interface Function0<R> {
    R invoke();
  }

  public static class EmptyStringFunction implements Function0<String> {
    @Override
    public String invoke() {
      return "";
    }
  }

  public static class NoOpFunction implements Function0<Object> {
    @Override
    public Object invoke() {
      return null;
    }
  }

  public static class CloseFunction implements Function0<Object> {
    final ScreenState screenState;
    final Function0<Object> onClose;

    CloseFunction(ScreenState screenState, Function0<Object> onClose) {
      this.screenState = screenState;
      this.onClose = onClose;
    }

    @Override
    public Object invoke() {
      screenState.selectedPage = 0;
      return onClose.invoke();
    }
  }

  public static class StringResource {
    public final String key;

    public StringResource(String key) {
      this.key = key;
    }

    public static String stringResource(StringResource resource, Composer composer) {
      Object defaultValue = composer.rememberedValue();
      if (defaultValue == Composer.EMPTY) {
        defaultValue = new EmptyStringFunction();
        composer.updateRememberedValue(defaultValue);
      }
      @SuppressWarnings("unchecked")
      Function0<String> fn = (Function0<String>) defaultValue;
      composer.changed(resource);
      return fn.invoke() + resource.key;
    }
  }

  public static class Composer {

    public static final Object EMPTY = new Object();

    private final ArrayList<Object> slots = new ArrayList<>();
    private int cursor = 0;
    private boolean inserting = true;

    public void resetForRecompose(int startCursor) {
      this.cursor = startCursor;
      this.inserting = false;
    }

    public void setInserting(boolean inserting) {
      this.inserting = inserting;
    }

    public int getCursor() {
      return cursor;
    }

    @NeverInline
    public boolean changed(Object value) {
      if (inserting) {
        slots.add(value);
        cursor++;
        return true;
      }
      Object prev = slots.get(cursor);
      boolean diff = !Objects.equals(prev, value);
      slots.set(cursor++, value);
      return diff;
    }

    @NeverInline
    public boolean changedInstance(Object value) {
      if (inserting) {
        slots.add(value);
        cursor++;
        return true;
      }
      Object prev = slots.get(cursor);
      boolean diff = prev != value;
      slots.set(cursor++, value);
      return diff;
    }

    @NeverInline
    public boolean changed(boolean value) {
      return changed(Boolean.valueOf(value));
    }

    @NeverInline
    public Object rememberedValue() {
      if (inserting) {
        slots.add(EMPTY);
        cursor++;
        return EMPTY;
      }
      return slots.get(cursor++);
    }

    @NeverInline
    public void updateRememberedValue(Object value) {
      slots.set(cursor - 1, value);
    }
  }

  public static class Pages {
    int count = 2;
  }

  public static class ScreenState {
    int selectedPage = 0;
  }

  public static class PaddingValues {
    int top = 16;
  }

  @NeverClassInline
  public static class RestartLambda implements Runnable {

    final Pages pages;
    final ScreenState screenState;
    final boolean isLandscape;
    final PaddingValues insets;
    final Function0<Object> onClose;
    final Composer composer;
    final int changed;

    RestartLambda(
        Pages pages,
        ScreenState screenState,
        boolean isLandscape,
        PaddingValues insets,
        Function0<Object> onClose,
        Composer composer,
        int changed) {
      this.pages = pages;
      this.screenState = screenState;
      this.isLandscape = isLandscape;
      this.insets = insets;
      this.onClose = onClose;
      this.composer = composer;
      this.changed = changed;
    }

    @Override
    @NeverInline
    public void run() {
      Main.statsPopup(
          pages,
          screenState,
          isLandscape,
          insets,
          onClose,
          composer,
          RecomposeScopeImplKt.updateChangedFlags(changed | 1));
    }
  }

  public static class Main {

    static Runnable restartLambda;
    static int popupSlotStart;
    static boolean showPopup;
    static final StringResource TITLE = new StringResource("stats_title");

    public static void main(String[] args) {
      Composer composer = new Composer();
      Pages pages = new Pages();
      ScreenState screenState = new ScreenState();
      PaddingValues insets = new PaddingValues();

      if (args.length > 100) {
        rememberPageViewport(pages, insets, composer, args.length);
      }

      // Frame 1: Parent composes without popup (records isLandscape, screenState, insets in slots).
      showPopup = false;
      parent(pages, screenState, false, insets, composer, 0);

      // Frame 2: Parent recomposes with popup opened; isLandscape is unchanged -> bit 0x80 set.
      showPopup = true;
      composer.resetForRecompose(0);
      parent(pages, screenState, false, insets, composer, 0);

      // Frame 3: StatsPopup's own restart scope recomposes.
      composer.resetForRecompose(popupSlotStart);
      restartLambda.run();
      System.out.println("OK");
    }

    @Composable
    @NeverInline
    public static void parent(
        Pages pages,
        ScreenState screenState,
        boolean isLandscape,
        PaddingValues insets,
        Composer composer,
        int changed) {
      int dirty = changed;
      if ((changed & 6) == 0) {
        dirty |=
            ((changed & 8) == 0 ? composer.changed(pages) : composer.changedInstance(pages))
                ? 4
                : 2;
      }
      if ((changed & 0x30) == 0) {
        dirty |=
            ((changed & 0x40) == 0
                    ? composer.changed(screenState)
                    : composer.changedInstance(screenState))
                ? 0x20
                : 0x10;
      }
      if ((changed & 0x180) == 0) {
        dirty |= composer.changed(isLandscape) ? 0x100 : 0x80;
      }
      if ((changed & 0xC00) == 0) {
        dirty |= composer.changed(insets) ? 0x800 : 0x400;
      }
      if (showPopup) {
        composer.setInserting(true);
        int pagesChanged = composer.changedInstance(pages) ? 4 : 2;
        popupSlotStart = composer.getCursor();
        int childChanged =
            (pagesChanged & 14) | 72 | (dirty & 112) | (dirty & 896) | (dirty & 7168);
        Function0<Object> onClose = new NoOpFunction();
        statsPopup(pages, screenState, isLandscape, insets, onClose, composer, childChanged);
      }
      if (System.currentTimeMillis() < 0) {
        parent(
            pages,
            screenState,
            isLandscape,
            insets,
            composer,
            RecomposeScopeImplKt.updateChangedFlags(changed | 1));
      }
    }

    @Composable
    @NeverInline
    public static boolean rememberPageViewport(
        Pages pages, PaddingValues insets, Composer composer, int changed) {
      return (changed & 0x70) == 0x20
          || ((changed & 0x40) != 0 && composer.changedInstance(insets));
    }

    @Composable
    @NeverInline
    public static void statsPopup(
        Pages pages,
        ScreenState screenState,
        boolean isLandscape,
        PaddingValues insets,
        Function0<Object> onClose,
        Composer composer,
        int changed) {
      int dirty = changed;
      if ((changed & 6) == 0) {
        dirty |=
            ((changed & 8) == 0 ? composer.changed(pages) : composer.changedInstance(pages))
                ? 4
                : 2;
      }
      if ((changed & 0x30) == 0) {
        dirty |=
            ((changed & 0x40) == 0
                    ? composer.changed(screenState)
                    : composer.changedInstance(screenState))
                ? 0x20
                : 0x10;
      }
      if ((changed & 0x180) == 0) {
        dirty |= composer.changed(isLandscape) ? 0x100 : 0x80;
      }
      if ((changed & 0xC00) == 0) {
        dirty |= composer.changed(insets) ? 0x800 : 0x400;
      }
      if ((changed & 0x6000) == 0) {
        dirty |= composer.changedInstance(onClose) ? 0x4000 : 0x2000;
      }

      boolean viewportChanged =
          rememberPageViewport(pages, insets, composer, (dirty & 14) | ((dirty >> 6) & 112));

      boolean invalid =
          viewportChanged
              | ((dirty & 0x70) == 0x20
                  || ((dirty & 0x40) != 0 && composer.changedInstance(screenState)))
              | ((dirty & 0xE000) == 0x4000
                  || ((dirty & 0x8000) != 0 && composer.changedInstance(onClose)));
      Object rememberedClose = composer.rememberedValue();
      if (invalid || rememberedClose == Composer.EMPTY) {
        rememberedClose = new CloseFunction(screenState, onClose);
        composer.updateRememberedValue(rememberedClose);
      }
      @SuppressWarnings("unchecked")
      Function0<Object> close = (Function0<Object>) rememberedClose;

      String title = StringResource.stringResource(TITLE, composer);
      if (System.currentTimeMillis() < 0) {
        close.invoke();
      }
      System.out.println(title);

      restartLambda =
          new RestartLambda(pages, screenState, isLandscape, insets, onClose, composer, changed);
    }
  }

  public static class RecomposeScopeImplKt {

    private static final int CHANGED_LOW_BIT_MASK = 0b001_001_001_001_001_001_001_001_001_001_0;
    private static final int CHANGED_HIGH_BIT_MASK = CHANGED_LOW_BIT_MASK << 1;
    private static final int CHANGED_MASK = ~(CHANGED_LOW_BIT_MASK | CHANGED_HIGH_BIT_MASK);

    @NeverInline
    public static int updateChangedFlags(int flags) {
      int lowBits = flags & CHANGED_LOW_BIT_MASK;
      int highBits = flags & CHANGED_HIGH_BIT_MASK;
      return (flags & CHANGED_MASK) | (lowBits | (highBits >> 1)) | ((lowBits << 1) & highBits);
    }
  }

  @Retention(RetentionPolicy.CLASS)
  public @interface Composable {}
}
