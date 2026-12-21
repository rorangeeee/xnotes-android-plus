package com.xnotes.ui

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

/*
 * Centralized motion tokens for restrained, easing-curve-driven transitions across xnotes+.
 * All curves decelerate smoothly without bouncy overshoot.
 */

/** Smooth deceleration for elements entering the viewport or expanding into place. */
val EaseEmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1.0f)

/** Swift acceleration for elements dismissing or collapsing out of view. */
val EaseEmphasizedAccelerate = CubicBezierEasing(0.3f, 0.0f, 0.8f, 0.15f)

/** Balanced emphasized curve for in-place morphs: sidebar width, pill glides, sub-page slides. */
val EaseEmphasizedStandard = CubicBezierEasing(0.2f, 0.0f, 0.0f, 1.0f)

/** Gentle ease-out for subtle fades, tint changes, micro-feedback, and chart animations. */
val EaseSmoothOut = CubicBezierEasing(0.22f, 1.0f, 0.36f, 1.0f)

const val MS_FAST = 140
const val MS_MENU = 200
const val MS_MENU_EXIT = 140
const val MS_PANEL = 260
const val MS_PANEL_EXIT = 200
const val MS_VIEW = 280
const val MS_VIEW_EXIT = 210

fun panelEnterFromStart(): EnterTransition =
    slideInHorizontally(tween(MS_PANEL, easing = EaseEmphasizedDecelerate)) { -it } +
        fadeIn(tween(180, easing = EaseSmoothOut))

fun panelExitToStart(): ExitTransition =
    slideOutHorizontally(tween(MS_PANEL_EXIT, easing = EaseEmphasizedAccelerate)) { -it } +
        fadeOut(tween(130, easing = EaseEmphasizedAccelerate))

fun sheetEnterFromEnd(): EnterTransition =
    slideInHorizontally(tween(MS_PANEL, easing = EaseEmphasizedDecelerate)) { it / 3 } +
        fadeIn(tween(180, easing = EaseSmoothOut))

fun sheetExitToEnd(): ExitTransition =
    slideOutHorizontally(tween(MS_PANEL_EXIT, easing = EaseEmphasizedAccelerate)) { it / 3 } +
        fadeOut(tween(130, easing = EaseEmphasizedAccelerate))

fun modalEnterFromBottom(): EnterTransition =
    slideInVertically(tween(MS_VIEW, easing = EaseEmphasizedDecelerate)) { it / 5 } +
        fadeIn(tween(220, easing = EaseSmoothOut))

fun modalExitToBottom(): ExitTransition =
    slideOutVertically(tween(MS_VIEW_EXIT, easing = EaseEmphasizedAccelerate)) { it / 6 } +
        fadeOut(tween(160, easing = EaseEmphasizedAccelerate))

fun modalEnterFromTop(): EnterTransition =
    slideInVertically(tween(MS_VIEW, easing = EaseEmphasizedDecelerate)) { -it / 5 } +
        fadeIn(tween(220, easing = EaseSmoothOut))

fun modalExitToTop(): ExitTransition =
    slideOutVertically(tween(MS_VIEW_EXIT, easing = EaseEmphasizedAccelerate)) { -it / 6 } +
        fadeOut(tween(160, easing = EaseEmphasizedAccelerate))

fun floatingBarEnter(fromBottom: Boolean = false): EnterTransition =
    fadeIn(tween(180, easing = EaseSmoothOut)) +
        scaleIn(tween(200, easing = EaseEmphasizedDecelerate), initialScale = 0.96f) +
        slideInVertically(tween(200, easing = EaseEmphasizedDecelerate)) { if (fromBottom) it / 3 else -it / 3 }

fun floatingBarExit(fromBottom: Boolean = false): ExitTransition =
    fadeOut(tween(130, easing = EaseEmphasizedAccelerate)) +
        scaleOut(tween(140, easing = EaseEmphasizedAccelerate), targetScale = 0.97f) +
        slideOutVertically(tween(140, easing = EaseEmphasizedAccelerate)) { if (fromBottom) it / 4 else -it / 4 }

fun menuSubpageTransition(forward: Boolean): ContentTransform {
    val dir = if (forward) 1 else -1
    return (slideInHorizontally(tween(MS_MENU, easing = EaseEmphasizedDecelerate)) { dir * (it / 5) } +
        fadeIn(tween(160, easing = EaseSmoothOut))) togetherWith
        (slideOutHorizontally(tween(MS_MENU_EXIT, easing = EaseEmphasizedAccelerate)) { -dir * (it / 6) } +
            fadeOut(tween(110, easing = EaseEmphasizedAccelerate))) using
        SizeTransform(clip = true) { _, _ -> tween(MS_MENU, easing = EaseEmphasizedStandard) }
}

fun viewFadeScaleTransition(): ContentTransform =
    (fadeIn(tween(220, delayMillis = 35, easing = EaseSmoothOut)) +
        scaleIn(tween(MS_VIEW, easing = EaseEmphasizedDecelerate), initialScale = 0.985f)) togetherWith
        fadeOut(tween(120, easing = EaseEmphasizedAccelerate))

/** Subtle eased entrance for modal dialogs: slight scale-up, upward settle, and fade. */
@Composable
fun Modifier.dialogEntrance(): Modifier {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        progress.animateTo(1f, tween(220, easing = EaseEmphasizedDecelerate))
    }
    return this.graphicsLayer {
        val t = progress.value.coerceIn(0f, 1f)
        alpha = t
        val s = 0.95f + 0.05f * t
        scaleX = s
        scaleY = s
        transformOrigin = TransformOrigin.Center
        translationY = (1f - t) * 10.dp.toPx()
    }
}

/** Subtle eased entrance for contextual floating bars anchored above or below content. */
@Composable
fun Modifier.floatingBarEntrance(key: Any? = Unit, fromAbove: Boolean = false): Modifier {
    val progress = remember(key) { Animatable(0f) }
    LaunchedEffect(key) {
        progress.animateTo(1f, tween(190, easing = EaseEmphasizedDecelerate))
    }
    return this.graphicsLayer {
        val t = progress.value.coerceIn(0f, 1f)
        alpha = t
        val s = 0.96f + 0.04f * t
        scaleX = s
        scaleY = s
        transformOrigin = TransformOrigin(0.5f, if (fromAbove) 0f else 1f)
        translationY = (1f - t) * (if (fromAbove) -6.dp.toPx() else 6.dp.toPx())
    }
}
