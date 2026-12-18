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
 * The annotated code uses reflection to indirectly access methods selected by annotations.
 *
 * This annotation indicates to optimizers or shrinkers that matching classes and their matching
 * annotated non-constructor methods should be preserved if the annotated code is reachable in the
 * final application build.
 *
 * @see UsesReflectionToAccessMethod
 * @see UsesReflectionToConstructAnnotated
 * @see UsesReflectionToAccessAnnotatedField
 */
@Retention(AnnotationRetention.BINARY)
@Repeatable
@Target(
    AnnotationTarget.CLASS,
    AnnotationTarget.FIELD,
    AnnotationTarget.FUNCTION,
    AnnotationTarget.CONSTRUCTOR,
)
public annotation class UsesReflectionToAccessAnnotatedMethod(

    /**
     * Annotation on the methods accessed by reflection.
     *
     * Either `methodAnnotatedBy` or [methodAnnotatedByName] must be specified.
     *
     * Mutually exclusive with [methodAnnotatedByName].
     */
    val methodAnnotatedBy: KClass<*> = Unspecified::class,

    /**
     * Annotation class name on the methods accessed by reflection.
     *
     * Either [methodAnnotatedBy] or `methodAnnotatedByName` must be specified.
     *
     * Mutually exclusive with [methodAnnotatedBy].
     */
    val methodAnnotatedByName: String = "",

    /**
     * Annotation on the classes containing the methods accessed by reflection.
     *
     * If neither `classAnnotatedBy` nor `classAnnotatedByName` is specified then matching methods
     * are kept regardless of class annotations.
     *
     * Mutually exclusive with [classAnnotatedByName].
     */
    val classAnnotatedBy: KClass<*> = Unspecified::class,

    /**
     * Annotation class name on the classes containing the methods accessed by reflection.
     *
     * If neither `classAnnotatedBy` nor `classAnnotatedByName` is specified then matching methods
     * are kept regardless of class annotations.
     *
     * Mutually exclusive with [classAnnotatedBy].
     */
    val classAnnotatedByName: String = "",

    /**
     * Class (and its subclasses / interface implementers) containing the methods accessed by
     * reflection.
     *
     * If neither `classConstant` nor `className` is specified then matching methods on any class
     * are kept.
     *
     * Mutually exclusive with [className].
     */
    val classConstant: KClass<*> = Unspecified::class,

    /**
     * Class name (and its subclasses / interface implementers) containing the methods accessed by
     * reflection.
     *
     * If neither `classConstant` nor `className` is specified then matching methods on any class
     * are kept.
     *
     * Mutually exclusive with [classConstant].
     */
    val className: String = "",
)
