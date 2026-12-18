/*
 * Copyright 2026 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

// ***********************************************************************************
// GENERATED FILE. DO NOT EDIT! See KeepItemAnnotationGenerator.java.
// ***********************************************************************************

// ***********************************************************************************
// MAINTAINED AND TESTED IN THE R8 REPO. PLEASE MAKE CHANGES THERE AND REPLICATE.
// ***********************************************************************************

package androidx.annotation.keep

import kotlin.reflect.KClass

/**
 * The annotated code uses reflection to read the name of a class/interface, or its subclasses /
 * interface implementers (for example, for logging or as a database key).
 *
 * This annotation indicates to optimizers or shrinkers that the name of matching classes that
 * remain in the final application build should not be minified or repackaged, if the annotated code
 * is reachable. Matching classes may still be shrunk if unused or have their access modified, and
 * their members may still be shrunk, optimized, or renamed if not otherwise kept.
 *
 * Either `classConstant` or `className` must be specified.
 */
@Retention(AnnotationRetention.BINARY)
@Repeatable
@Target(
    AnnotationTarget.CLASS,
    AnnotationTarget.FIELD,
    AnnotationTarget.FUNCTION,
    AnnotationTarget.CONSTRUCTOR,
)
public annotation class UsesReflectionToReadClassName(

    /**
     * Class (and its subclasses / interface implementers) whose name is read by reflection.
     *
     * Either `classConstant` or [className] must be specified.
     *
     * Mutually exclusive with [className].
     */
    val classConstant: KClass<*> = Unspecified::class,

    /**
     * Class name (and its subclasses / interface implementers) whose name is read by reflection.
     *
     * Either [classConstant] or `className` must be specified.
     *
     * Mutually exclusive with [classConstant].
     */
    val className: String = "",
)
