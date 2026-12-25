package me.rerere.rikkahub.ui.components.ui

import android.view.Window
import android.view.WindowManager
import androidx.compose.runtime.remember
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import me.rerere.rikkahub.utils.getActivity
import java.util.WeakHashMap

private object KeepScreenOnController {
    private val holders = WeakHashMap<Window, Int>()

    @Synchronized
    fun acquire(window: Window) {
        val count = holders[window] ?: 0
        holders[window] = count + 1
        if (count == 0) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    @Synchronized
    fun release(window: Window) {
        val count = holders[window] ?: return
        if (count <= 1) {
            holders.remove(window)
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            holders[window] = count - 1
        }
    }
}

@Composable
fun KeepScreenOn(active: Boolean) {
    val context = LocalContext.current
    val window = remember(context) { context.getActivity()?.window }
    DisposableEffect(window, active) {
        if (active) window?.let(KeepScreenOnController::acquire)
        onDispose { if (active) window?.let(KeepScreenOnController::release) }
    }
}

@Composable
fun KeepScreenOn() {
    val context = LocalContext.current
    DisposableEffect(Unit) {
        val window = context.getActivity()?.window
        window?.let(KeepScreenOnController::acquire)
        onDispose {
            window?.let(KeepScreenOnController::release)
        }
    }
}
