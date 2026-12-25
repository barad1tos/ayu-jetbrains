package dev.ayuislands.accent

import com.intellij.ide.impl.ProjectUtil
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.wm.IdeFocusManager
import com.intellij.openapi.wm.WindowManager
import com.intellij.util.concurrency.annotations.RequiresEdt
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.SwingUtilities

private val log = Logger.getInstance("dev.ayuislands.accent.ActiveProject")
private val osActiveFrameFailureLogged = AtomicBoolean(false)
private val windowManagerUnavailableLogged = AtomicBoolean(false)

/** Finds the focused project for Settings, including when the IDE is inactive. */
@RequiresEdt
internal fun resolveFocusedProject(): Project? {
    resolveActiveProject()?.let { return it }

    IdeFocusManager
        .getGlobalInstance()
        .lastFocusedFrame
        ?.project
        ?.takeIf { it.isUsable() }
        ?.let { return it }
    return ProjectManager
        .getInstance()
        .openProjects
        .firstOrNull { it.isUsable() }
}

/**
 * Scans open project frames for the one whose ancestor window is OS-active. Each frame
 * access is wrapped in try/catch because frames can be mid-dispose during a shutdown
 * race; one bad frame must not break the scan for a healthy one. Error paths — a null
 * `WindowManager` service and per-frame failures — log at WARN on first occurrence then
 * degrade to DEBUG so user-submitted idea.log captures the pathology while interactive
 * sessions do not drown in noise across repeated Apply / LAF-change / rotation-tick
 * calls.
 */
@RequiresEdt
private fun osActiveProjectFrame(): Project? {
    val windowManager = WindowManager.getInstance()
    if (windowManager == null) {
        val context = "thread=${Thread.currentThread().name}"
        if (windowManagerUnavailableLogged.compareAndSet(false, true)) {
            log.warn(
                "WindowManager unavailable during OS-active project resolution ($context) " +
                    "(further occurrences at DEBUG)",
            )
        } else {
            log.debug("WindowManager unavailable during OS-active project resolution ($context)")
        }
        return null
    }
    val frames = windowManager.allProjectFrames
    for (index in frames.indices) {
        val frame = frames[index]
        var probedName: String? = null
        try {
            val project = frame.project ?: continue
            // Platform contract: `Project.getName()` is a safe bookmarked-name
            // accessor that does not throw even on a mid-dispose instance. A
            // prior `runCatching { project.name }.getOrNull()` here swallowed
            // the entire [Throwable] surface (Pattern B) for no defensive
            // benefit — drop the wrapper and read the property directly.
            probedName = project.name
            if (!project.isUsable()) continue
            val window = SwingUtilities.getWindowAncestor(frame.component) ?: continue
            if (window.isActive) return project
        } catch (exception: RuntimeException) {
            exception.rethrowIfCancelled()
            val context =
                "index=$index, project=${probedName ?: "<unresolved>"}, " +
                    "thread=${Thread.currentThread().name}"
            if (osActiveFrameFailureLogged.compareAndSet(false, true)) {
                log.warn(
                    "Skipping frame during OS-active resolution ($context) " +
                        "(further failures logged at DEBUG)",
                    exception,
                )
            } else {
                log.debug("Skipping frame during OS-active resolution ($context)", exception)
            }
        }
    }
    return null
}

/** Finds the project that owns the active window or frame. */
@RequiresEdt
internal fun resolveActiveProject(): Project? =
    ProjectUtil.getActiveProject()?.takeIf { it.isUsable() } ?: osActiveProjectFrame()

private fun Project.isUsable(): Boolean = !isDefault && !isDisposed
