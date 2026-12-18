package dev.ayuislands.accent

import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.wm.WindowManager
import org.jetbrains.annotations.TestOnly
import java.awt.Color
import java.awt.Component
import java.awt.Container
import java.awt.Window
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap
import javax.swing.JComponent
import javax.swing.SwingUtilities

/**
 * Live Swing peer refresher for chrome surfaces — finds peers and mutates their
 * `background` directly + forces a `repaint`.
 *
 * Why is this needed on top of UIManager writes + the apply-path `notifyOnly` hook?
 * Platform chrome peers (`IdeStatusBarImpl`, `MyNavBarWrapperPanel`,
 * `com.intellij.toolWindow.Stripe`, internal `MainToolbar`, `OnePixelDivider`) cache
 * colors at creation or on the prior LAF event — UIManager.put alone does NOT cause
 * already-rendered components to re-read the key.
 *
 * Most target peer classes are internal / package-private (`Stripe`, `MainToolbar`,
 * `OnePixelDivider`, `MyNavBarWrapperPanel`), so we cannot import them. All lookups
 * walk `Window.getWindows()` and match by runtime class-name string.
 * `JComponent#setBackground` is safe on any live peer on the EDT.
 *
 * Pattern G symmetry: every `refresh*` has a matching `clear*` that sets the
 * background to `null` (returns the component to LAF default). Callers wire both
 * apply and revert.
 *
 * EDT: callers MUST already be on EDT — Swing background mutation + repaint are
 * EDT-only. `AccentApplicator` dispatches its step plan through
 * `AccentApplyPlanRunner`, which satisfies this precondition.
 */
internal object LiveChromeRefresher {
    private val log = Logger.getInstance(LiveChromeRefresher::class.java)

    /**
     * Set of Container class names that have already produced a WARN for a
     * `.components` read failure. Subsequent failures on the same class drop to
     * DEBUG to avoid log spam, but the first occurrence per container class is
     * loud because it almost always indicates a broken custom `Container`
     * override in a third-party plugin — reportable, not just defensive.
     *
     * Capped at [BROKEN_CONTAINER_LOG_CAP] entries so a pathological IDE
     * session (1000+ transient Container subclasses all throwing) cannot let
     * the set grow unbounded; on overflow the latch resets and the next
     * encounter of any class re-logs at WARN.
     */
    private val brokenContainerLogged: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /**
     * Upper bound on [brokenContainerLogged]. A typical IDE session sees
     * ~5-10 distinct Container subclasses; 64 leaves plenty of headroom before
     * the cap triggers.
     */
    private const val BROKEN_CONTAINER_LOG_CAP = 64

    /**
     * Fully-qualified class name of the IntelliJ 2026.1 Compact Navigation panel
     * that hosts the path widget breadcrumb inside the status bar tree. Verified
     * via UI Inspector against `IdeStatusBarImpl → StatusBarPanel → NavBarContainer
     * → JBScrollPane → JBViewport → StaticNavBarPanel → NewNavBarPanel →
     * NavBarItemComponent`.
     *
     * The panel pins its own `setBackground(JBUI.CurrentTheme.List.BACKGROUND)`
     * inside its initialiser, so the chrome tint applied to the root status bar
     * peer never reaches it through Swing inheritance. We have to set the
     * panel's `background` directly on every `apply` and null it on `revert`.
     *
     * `@ApiStatus.Internal` (intellij-community commit `3ebc4199`, 2025-10-03) —
     * runtime class-name match is the supported lookup pattern (same approach
     * already used elsewhere in this file for `MainToolbar` / `OnePixelDivider`).
     */
    private const val NAVBAR_COMPACT_PANEL_FQN = "com.intellij.platform.navbar.frontend.ui.NewNavBarPanel"
    private val navBarCompactPanel = ClassFqn.require(NAVBAR_COMPACT_PANEL_FQN)

    /**
     * Test-only reset for [brokenContainerLogged]. `ChromeBaseColors` clears
     * its sibling latch via `refresh()` (LAF-driven), but there is no
     * equivalent trigger for a per-session container latch in production, so
     * tests use this hook to isolate order-dependent assertions.
     */
    @TestOnly
    internal fun resetBrokenContainerLoggedForTests() {
        brokenContainerLogged.clear()
    }

    // --- Typed entry points ---
    //
    // Sealed [ChromeTarget] collapses the prior 6-entry API (refresh/clear × 3
    // peer strategies) into two methods. Dispatch is exhaustive — adding a new
    // ChromeTarget variant is a compile-time pattern-match failure, not a silent
    // new overload. Internal helpers (refreshOnTree*, clearOnTree*) stay
    // `internal` for the tree-walk tests that build synthetic Container trees.

    /** Refreshes the live peer described by [target] with [color]. */
    fun refresh(
        target: ChromeTarget,
        color: Color,
    ) = paint(target, color)

    /** Clears installed backgrounds so the live peer can inherit the LAF default. */
    fun clear(target: ChromeTarget) = paint(target, null)

    private fun paint(
        target: ChromeTarget,
        color: Color?,
    ) = visitPeers(target, { ChromePeerOverrides.put(it, color) }, JComponent::repaint)

    /** Visits the same realized components for both direct refresh and a prepared Studio Apply. */
    internal fun visitPeers(
        target: ChromeTarget,
        visit: (JComponent) -> Unit,
        repaint: (JComponent) -> Unit = {},
    ) {
        val visitAndRepaint: (JComponent) -> Unit = {
            visit(it)
            repaint(it)
        }
        when (target) {
            ChromeTarget.StatusBar ->
                forEachUsableStatusBarComponent { root ->
                    visit(root)
                    // Compact navigation pins its own background instead of inheriting the status bar's.
                    visitOnTree(root, navBarCompactPanel, visit = visitAndRepaint)
                    repaint(root)
                }

            is ChromeTarget.ByClassName ->
                forEachShowingWindow { visitOnTree(it, target.fqn, visit = visitAndRepaint) }

            is ChromeTarget.ByClassNameInside ->
                forEachShowingWindow { visitOnTree(it, target.target, target.ancestor, visitAndRepaint) }
        }
    }

    private inline fun forEachUsableStatusBarComponent(action: (JComponent) -> Unit) {
        val projectManager = safeService("ProjectManager") { ProjectManager.getInstance() } ?: return
        val windowManager = safeService("WindowManager") { WindowManager.getInstance() } ?: return
        for (project in projectManager.openProjects) {
            if (!project.isUsable()) continue
            val statusBar = windowManager.getStatusBar(project) ?: continue
            val component = statusBar.component ?: continue
            action(component)
        }
    }

    /**
     * Pattern B: narrow the service-lookup catch to [RuntimeException] so
     * [OutOfMemoryError] / [NoClassDefFoundError] during a shutdown race
     * still propagate — the prior `runCatching { ... }.onFailure { log.debug(...) }`
     * swallowed the full [Throwable] surface on the hot live-refresh path.
     * The `?: return` on the call site is expected during shutdown (both
     * services can legitimately report null).
     */
    private inline fun <T : Any> safeService(
        name: String,
        crossinline lookup: () -> T?,
    ): T? =
        try {
            lookup()
        } catch (exception: RuntimeException) {
            if (exception.isAccentCancellation()) throw exception
            log.debug("$name unavailable during live refresh", exception)
            null
        }

    /**
     * Iterates top-level windows, skipping ones that are not [Window.isShowing] (disposed,
     * hidden, pooled popups). Ordinary standalone per-window failures stay isolated
     * so one flaky peer does not abort the remaining windows.
     *
     * Uses [Window.getWindows] (broader than `WindowManager.allProjectFrames`) to catch
     * pooled dialogs and detached popups that still cache stale chrome colors; the
     * [Window.isShowing] filter keeps the walk safe by skipping disposed/hidden peers.
     *
     * Catches [RuntimeException] rather than using `runCatching` (which would also
     * swallow [Error] — [OutOfMemoryError], [StackOverflowError]) so catastrophic JVM
     * failures still propagate and don't get quietly logged at DEBUG. The Swing /
     * AWT peer surface only throws [RuntimeException] subtypes (NPE on disposed peer,
     * ClassCast on reflective match, IllegalState on detached frame), so narrowing
     * the catch here also satisfies detekt's TooGenericExceptionCaught.
     *
     * Known pending recovery failures always propagate. During an uncommitted
     * [AccentApplyScope], ordinary peer write failures also reach child recovery.
     */
    private inline fun forEachShowingWindow(action: (Window) -> Unit) {
        val windows =
            try {
                Window.getWindows()
            } catch (exception: RuntimeException) {
                if (exception.isAccentCancellation()) throw exception
                log.warn(
                    "Live refresh could not enumerate AWT windows; skipping pass",
                    exception,
                )
                return
            }
        for (window in windows) {
            if (!window.isShowing) continue
            visitPeer("Live refresh skipped for ${window.javaClass.simpleName}") { action(window) }
        }
    }

    /** Shares tree/window isolation while preserving known recovery and scoped write failures. */
    private inline fun visitPeer(
        failureMessage: String,
        action: () -> Unit,
    ) {
        try {
            action()
        } catch (recovery: PeerRecoveryFailure) {
            throw recovery
        } catch (exception: RuntimeException) {
            if (exception.isAccentCancellation() ||
                (SwingUtilities.isEventDispatchThread() && AccentApplyScope.active?.isCommitted == false)
            ) {
                throw exception
            }
            log.debug(failureMessage, exception)
        }
    }

    /** Applies a tint using the same tree traversal as a live refresh. */
    internal fun refreshOnTree(
        root: Component,
        classNameFqn: ClassFqn,
        color: Color,
    ) = paintOnTree(root, classNameFqn, color)

    internal fun clearOnTree(
        root: Component,
        classNameFqn: ClassFqn,
    ) = paintOnTree(root, classNameFqn, null)

    internal fun refreshOnTreeInsideAncestor(
        root: Component,
        targetFqn: ClassFqn,
        ancestorFqn: ClassFqn,
        color: Color,
    ) = paintOnTree(root, targetFqn, color, ancestorFqn)

    internal fun clearOnTreeInsideAncestor(
        root: Component,
        targetFqn: ClassFqn,
        ancestorFqn: ClassFqn,
    ) = paintOnTree(root, targetFqn, null, ancestorFqn)

    private fun paintOnTree(
        root: Component,
        target: ClassFqn,
        color: Color?,
        ancestor: ClassFqn? = null,
    ) = visitOnTree(root, target, ancestor) { component ->
        ChromePeerOverrides.put(component, color)
        component.repaint()
    }

    private fun visitOnTree(
        root: Component,
        target: ClassFqn,
        ancestor: ClassFqn? = null,
        visit: (JComponent) -> Unit,
    ) {
        walk(root) { component ->
            if (component !is JComponent || component.javaClass.name != target.value) return@walk
            if (ancestor == null || hasAncestorWithClassName(component, ancestor)) {
                visit(component)
            }
        }
    }

    /** Walks the parent chain of [component] looking for a container whose runtime class name equals [ancestorFqn]. */
    private fun hasAncestorWithClassName(
        component: Component,
        ancestorFqn: ClassFqn,
    ): Boolean {
        var current: Container? = component.parent
        while (current != null) {
            if (current.javaClass.name == ancestorFqn.value) return true
            current = current.parent
        }
        return false
    }

    /**
     * Iteratively walks [component] and its descendants, invoking [visit] per node.
     * [ArrayDeque]-based BFS so a pathological deeply nested container tree
     * cannot blow the JVM thread stack. A naïve recursive version would be
     * capped only by whatever headroom the EDT happened to have, and a
     * malicious plugin could emit a container chain deep enough to trigger
     * [StackOverflowError] mid-apply. Iterative traversal bounds growth to
     * heap (orders of magnitude more slack) and keeps per-visit try/catch +
     * broken-container logging semantics.
     *
     * Ordinary standalone visits are isolated; known pending recovery failures propagate.
     * During an uncommitted [AccentApplyScope], ordinary peer write failures also
     * reach child recovery. Unreadable child lists retain their per-subtree isolation.
     * Catches [RuntimeException] rather than
     * [Throwable] so [Error]s
     * ([OutOfMemoryError], [StackOverflowError]) still propagate instead of being
     * silently swallowed at DEBUG, and narrower than [Exception] so detekt's
     * TooGenericExceptionCaught stays happy — the Swing peer surface only throws
     * [RuntimeException] subtypes anyway.
     */
    private fun walk(
        component: Component,
        visit: (Component) -> Unit,
    ) {
        val queue: ArrayDeque<Component> = ArrayDeque()
        queue.addLast(component)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            visitPeer("Live refresh visit failed on ${current.javaClass.name}") { visit(current) }
            if (current !is Container) continue
            val children =
                try {
                    current.components
                } catch (exception: RuntimeException) {
                    if (exception.isAccentCancellation()) throw exception
                    logBrokenContainer(current, exception)
                    continue
                }
            for (child in children) {
                queue.addLast(child)
            }
        }
    }

    /**
     * WARN on first encounter per container class, DEBUG thereafter. A throwing
     * `Container.components` read is a reportable defect (likely a broken
     * custom `Container` override in a third-party plugin) — the first
     * occurrence must be loud; subsequent hits in the same session drop to
     * DEBUG so the log doesn't flood.
     */
    private fun logBrokenContainer(
        component: Container,
        exception: RuntimeException,
    ) {
        val className = component.javaClass.name
        if (brokenContainerLogged.add(className)) {
            log.warn(
                "Live refresh could not read children of $className — " +
                    "subtree will be skipped every apply; further hits log at DEBUG",
                exception,
            )
        } else {
            log.debug("Live refresh could not read children of $className", exception)
        }
        // Cap the set so a pathological session can't leak. On overflow we
        // clear and the next encounter re-warns — acceptable trade-off vs
        // unbounded memory growth.
        if (brokenContainerLogged.size > BROKEN_CONTAINER_LOG_CAP) {
            brokenContainerLogged.clear()
        }
    }

    private fun Project.isUsable(): Boolean = !isDefault && !isDisposed
}
