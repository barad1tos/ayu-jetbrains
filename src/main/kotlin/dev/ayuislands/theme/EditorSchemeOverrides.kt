package dev.ayuislands.theme

import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.editor.colors.ColorKey
import com.intellij.openapi.editor.colors.EditorColorsScheme
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.editor.colors.impl.AbstractColorsScheme
import com.intellij.openapi.editor.markup.TextAttributes
import com.intellij.openapi.options.Scheme
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.util.JDOMUtil
import com.intellij.ui.ColorUtil
import dev.ayuislands.accent.AccentApplyScope
import dev.ayuislands.accent.AccentCheckpoint
import dev.ayuislands.accent.AccentElementId
import dev.ayuislands.accent.combineUiFailures
import dev.ayuislands.accent.restoreAccentCheckpoints
import org.jdom.Element
import java.awt.Color
import java.util.Base64
import java.util.EnumMap
import java.util.IdentityHashMap
import javax.swing.SwingUtilities
import kotlin.coroutines.cancellation.CancellationException

internal sealed interface EditorSchemeOwner {
    data class Element(
        val id: AccentElementId,
    ) : EditorSchemeOwner

    data object AlwaysOn : EditorSchemeOwner

    data object Syntax : EditorSchemeOwner

    data object Vcs : EditorSchemeOwner
}

internal enum class OverrideWriteResult {
    APPLIED,
    RELINQUISHED,
    SKIPPED,
}

internal object EditorSchemeOverrides {
    private val log = logger<EditorSchemeOverrides>()
    private val lock = Any()
    private val states = IdentityHashMap<EditorColorsScheme, MutableMap<SchemeEntry, OverrideState>>()
    private val elementEnabled = EnumMap<AccentElementId, Boolean>(AccentElementId::class.java)
    val checkpoints = SchemeCheckpoints()

    internal data class SchemeCheckpoint(
        val scheme: EditorColorsScheme,
        val entries: Map<SchemeEntry, CheckpointEntry>,
    )

    internal data class CheckpointEntry(
        val directValue: SchemeValue,
        val overrideState: OverrideState?,
        val metadataValue: String?,
    )

    internal class PreparedOverride(
        val recovery: Recovery.Record?,
        private val liveAttributes: Recovery.LiveAttributes? = null,
        private val write: () -> OverrideWriteResult,
    ) {
        val changesLiveAttributes: Boolean
            get() = liveAttributes?.changesValue == true

        fun apply(): OverrideWriteResult = write()

        fun isApplied(scheme: AbstractColorsScheme): Boolean =
            Recovery.isApplied(scheme, checkNotNull(recovery), liveAttributes)

        fun restore(scheme: AbstractColorsScheme): Recovery.Status =
            Recovery.restore(scheme, checkNotNull(recovery), liveAttributes)
    }

    internal object Recovery {
        data class Cell(
            val directValue: String,
            val metadata: String?,
        )

        data class Record(
            val metadataKey: String,
            val before: Cell,
            val written: Cell,
        )

        // The platform's attribute XML drops alpha. A live Apply can still compare and restore the exact attribute.
        data class LiveAttributes(
            val before: CheckpointEntry,
            val written: CheckpointEntry,
        ) {
            val changesValue: Boolean get() = before.directValue != written.directValue
        }

        enum class Status { RESTORED, OWNED, FOREIGN }

        /** Capture the return of this owner's entries before applying any changes to the scheme. */
        fun prepareRestore(
            scheme: AbstractColorsScheme,
            owner: EditorSchemeOwner,
            rearm: Boolean = false,
        ): List<PreparedOverride> = OverrideWrites.prepareRestore(scheme, owner, rearm)

        fun prepareSyntaxAttributes(
            scheme: AbstractColorsScheme,
            attributes: Map<TextAttributesKey, TextAttributes>,
            materializedKeys: Set<String>,
        ): List<PreparedOverride> = OverrideWrites.prepareSyntaxAttributes(scheme, attributes, materializedKeys)

        fun observe(
            scheme: AbstractColorsScheme,
            record: Record,
        ): Cell = synchronized(lock) { observe(scheme, entry(record.metadataKey)) }

        /** The editor can omit direct values equal to the original of an editable scheme. */
        class SavedScheme(
            private val scheme: AbstractColorsScheme,
            private val declaredAttributes: Set<String>,
        ) {
            fun matches(
                target: AbstractColorsScheme,
                record: Record,
                expected: Cell,
            ): Boolean {
                if (observe(scheme, record) == expected) return true
                return synchronized(lock) {
                    val entry = entry(record.metadataKey)
                    val liveValue = read(target, entry, isBaseline = defines(target, entry))
                    matchesOmission(target, entry, expected, liveValue)
                }
            }

            // After restart a default scheme can supply the omitted value through its parent.
            fun resolveOmission(
                target: AbstractColorsScheme,
                record: Record,
                current: Cell,
            ): Cell {
                if (classify(record, current) != Status.FOREIGN) return current
                val entry = entry(record.metadataKey)
                if (defines(target, entry)) return current
                val effective = read(target, entry)
                val inherited = observe(target, entry, effective)
                if (classify(record, inherited) == Status.FOREIGN) return current
                check(matchesOmission(target, entry, inherited, effective, record)) {
                    "Could not confirm the omitted editor value for ${entry.metadataKey}"
                }
                return inherited
            }

            private fun matchesOmission(
                target: AbstractColorsScheme,
                entry: SchemeEntry,
                expected: Cell,
                liveValue: SchemeValue,
                rollback: Record? = null,
            ): Boolean {
                if (defines(scheme, entry)) return false
                if (entry is SchemeEntry.AttributesEntry && entry.key.externalName in declaredAttributes) return false
                val original = sharedOriginal(target) ?: return false
                if (liveValue != read(original, entry, isBaseline = true)) return false
                return confirmsOmission(
                    expected,
                    scheme.metaProperties.getProperty(entry.metadataKey),
                    target.metaProperties.getProperty(entry.metadataKey),
                    liveValue,
                    rollback,
                )
            }

            private fun sharedOriginal(target: AbstractColorsScheme): AbstractColorsScheme? {
                val original = target.original ?: return null
                val parent = target.parentScheme ?: return null
                // IDEA exposes the editable copy and keeps its default or bundled original hidden.
                if (original.isVisible || target.name != Scheme.EDITABLE_COPY_PREFIX + original.name) return null
                if (parent !== original && parent !== original.parentScheme) return null
                if (scheme.name != target.name || scheme.parentScheme !== parent) return null
                return original.takeIf { scheme.original === it }
            }

            // An explicit inheritance marker is a user choice, even if it resolves to the same value.
            private fun defines(
                source: AbstractColorsScheme,
                entry: SchemeEntry,
            ): Boolean =
                when (entry) {
                    is SchemeEntry.ColorEntry -> entry.key in source.directlyDefinedColors
                    is SchemeEntry.AttributesEntry -> entry.key.externalName in source.directlyDefinedAttributes
                }
        }

        fun confirmsOmission(
            expected: Cell,
            savedMetadata: String?,
            liveMetadata: String?,
            liveValue: SchemeValue,
            rollback: Record? = null,
        ): Boolean {
            // Before a retry, the live rollback can be one save ahead of the file.
            val pendingSave =
                rollback != null && expected == rollback.before && savedMetadata == rollback.written.metadata
            return (savedMetadata == expected.metadata || pendingSave) &&
                liveMetadata == expected.metadata &&
                OverrideCodec.encodeValue(liveValue) == expected.directValue
        }

        fun isApplied(
            scheme: AbstractColorsScheme,
            record: Record,
            liveAttributes: LiveAttributes?,
        ): Boolean =
            synchronized(lock) {
                val entry = entry(record.metadataKey)
                val direct = read(scheme, entry, isBaseline = true)
                observe(scheme, entry, direct) == record.written &&
                    (liveAttributes == null || direct == liveAttributes.written.directValue)
            }

        fun classify(
            record: Record,
            current: Cell,
        ): Status =
            when (current) {
                record.before -> Status.RESTORED
                record.written -> Status.OWNED
                // A metadata-first apply or a value-first rollback can stop between writes.
                record.before.copy(metadata = record.written.metadata) -> Status.OWNED
                else -> Status.FOREIGN
            }

        /** Restore the entry on a scheme whose identity has already been qualified by the caller. */
        fun restore(
            scheme: AbstractColorsScheme,
            record: Record,
            liveAttributes: LiveAttributes? = null,
            saved: SavedScheme? = null,
        ): Status =
            synchronized(lock) {
                val entry = entry(record.metadataKey)
                val live = read(scheme, entry, isBaseline = true)
                val direct = observe(scheme, entry, live)
                val current = saved?.resolveOmission(scheme, record, direct) ?: direct
                val status = classify(record, current, live, liveAttributes)
                if (status != Status.OWNED) return status

                val baseline = liveAttributes?.before?.overrideState ?: OverrideMetadata.decode(record.before.metadata)
                val applied = liveAttributes?.written?.overrideState ?: OverrideMetadata.decode(record.written.metadata)
                val owner = baseline?.owner ?: applied?.owner
                val vcsBackground = entry is SchemeEntry.AttributesEntry && owner == EditorSchemeOwner.Vcs
                val cached = states[scheme]?.get(entry)
                if (!matchesRecordedOwner(cached, baseline, applied, record, vcsBackground)) return Status.FOREIGN
                val original =
                    liveAttributes?.before?.directValue ?: OverrideCodec.decodeValue(record.before.directValue)
                val restoreValue =
                    if (vcsBackground) {
                        restoreVcsValue(original, record, cached, live) { read(scheme, entry) }
                    } else {
                        original
                    }
                if (restoreValue == null) return Status.FOREIGN
                val restoredOwner = restoreOwnerState(baseline, cached, live, restoreValue)
                val desired = CheckpointEntry(restoreValue, restoredOwner, record.before.metadata)
                scheme.setSaveNeeded(true)
                val afterValue =
                    if (isBaselineValue(record, current, live, liveAttributes)) {
                        // A metadata-only rollback must leave an omitted original absent.
                        direct
                    } else {
                        writeComponent(scheme, entry, desired, RestoreComponent.VALUE)
                        val restored = read(scheme, entry, isBaseline = true)
                        val cell = observe(scheme, entry, restored)
                        if (classify(record, cell, restored, liveAttributes) == Status.FOREIGN) return Status.FOREIGN
                        check(isBaselineValue(record, cell, restored, liveAttributes)) {
                            "Could not restore editor value for ${entry.metadataKey}"
                        }
                        cell
                    }
                // Keep the live owner aligned even if the metadata setter writes and then fails.
                writeComponent(scheme, entry, desired, RestoreComponent.OWNERSHIP)
                if (afterValue.metadata != record.before.metadata) {
                    writeComponent(scheme, entry, desired, RestoreComponent.METADATA)
                }
                check(observe(scheme, entry) == afterValue.copy(metadata = record.before.metadata)) {
                    "Could not restore editor metadata for ${entry.metadataKey}"
                }
                Status.RESTORED
            }

        private fun isBaselineValue(
            record: Record,
            current: Cell,
            direct: SchemeValue,
            liveAttributes: LiveAttributes?,
        ): Boolean =
            if (liveAttributes == null) {
                current.directValue == record.before.directValue
            } else {
                direct == liveAttributes.before.directValue
            }

        private fun classify(
            record: Record,
            current: Cell,
            direct: SchemeValue,
            liveAttributes: LiveAttributes?,
        ): Status {
            if (liveAttributes == null) return classify(record, current)
            val before = direct == liveAttributes.before.directValue
            return when {
                before && current.metadata == record.before.metadata -> Status.RESTORED
                (before || direct == liveAttributes.written.directValue) &&
                    current.metadata == record.written.metadata -> Status.OWNED
                else -> Status.FOREIGN
            }
        }

        private fun restoreOwnerState(
            baseline: OverrideState?,
            cached: OverrideState?,
            live: SchemeValue,
            restored: SchemeValue,
        ): OverrideState? {
            if (baseline !is OverrideState.Owned ||
                baseline.owner != EditorSchemeOwner.Vcs ||
                baseline.original != SchemeValue.InheritedAttributes
            ) {
                return baseline
            }
            if (cached is OverrideState.Owned &&
                cached.lastWritten == restored &&
                OverrideCodec.encode(cached) == OverrideCodec.encode(baseline)
            ) {
                return cached
            }
            val ownedLiveValue =
                (cached as? OverrideState.Owned)?.lastWritten?.let { expected ->
                    OverrideWrites.matchesVcsStyle(expected, live)
                } == true
            return if ((live == SchemeValue.InheritedAttributes || ownedLiveValue) &&
                OverrideCodec.encodeValue(restored) == OverrideCodec.encodeValue(baseline.lastWritten)
            ) {
                baseline.copy(lastWritten = restored)
            } else {
                baseline
            }
        }

        private fun matchesRecordedOwner(
            cached: OverrideState?,
            baseline: OverrideState?,
            applied: OverrideState?,
            record: Record,
            vcsBackground: Boolean,
        ): Boolean {
            if (cached == null || cached == baseline || cached == applied) return true
            if (!vcsBackground) return false
            val encoded = OverrideCodec.encode(cached)
            return encoded == record.before.metadata || encoded == record.written.metadata
        }

        private inline fun restoreVcsValue(
            original: SchemeValue,
            record: Record,
            cached: OverrideState?,
            live: SchemeValue,
            readEffective: () -> SchemeValue,
        ): SchemeValue? {
            val inheritedOwner =
                (cached as? OverrideState.Owned)?.takeIf { it.original == SchemeValue.InheritedAttributes }
            if (inheritedOwner != null &&
                live is SchemeValue.AttributesValue &&
                !OverrideWrites.matchesVcsStyle(inheritedOwner.lastWritten, live)
            ) {
                return null
            }
            if ((original as? SchemeValue.AttributesValue)?.value != null) {
                val attributes = if (live == SchemeValue.InheritedAttributes) readEffective() else live
                return OverrideWrites.restoreVcsBackground(original, attributes)
            }
            if (OverrideCodec.encodeValue(live) == record.before.directValue) return original

            // Returning an absent or inherited attribute would replace any effects added in memory.
            val cachedWrite = (cached as? OverrideState.Owned)?.lastWritten
            val applied =
                cachedWrite?.takeIf { OverrideCodec.encodeValue(it) == record.written.directValue }
                    ?: OverrideCodec.decodeValue(record.written.directValue)
            return original.takeIf { live == applied }
        }

        private fun entry(metadataKey: String): SchemeEntry =
            requireNotNull(metadataKey.takeIf { it.startsWith(METADATA_PREFIX) }?.let(SchemeEntry::fromMetadataKey)) {
                "Invalid editor override recovery key"
            }

        private fun observe(
            scheme: AbstractColorsScheme,
            entry: SchemeEntry,
            direct: SchemeValue = read(scheme, entry, isBaseline = true),
        ): Cell =
            Cell(
                OverrideCodec.encodeValue(direct),
                scheme.metaProperties.getProperty(entry.metadataKey),
            )
    }

    internal class PreviewCheckpoint(
        val original: SchemeCheckpoint,
        val expected: MutableMap<SchemeEntry, CheckpointEntry>,
        val pending: MutableSet<SchemeEntry>,
    )

    internal data class PreviewRestoreAttempt(
        val completed: Set<PreviewCheckpoint>,
        val failures: List<RuntimeException>,
        val cancellation: RuntimeException?,
        val changed: Boolean,
    )

    fun writeColor(
        scheme: EditorColorsScheme,
        owner: EditorSchemeOwner,
        key: ColorKey,
        value: Color?,
    ) {
        OverrideWrites.write(scheme, owner, SchemeEntry.ColorEntry(key), SchemeValue.ColorValue(value))
    }

    fun writeAttributes(
        scheme: EditorColorsScheme,
        owner: EditorSchemeOwner,
        key: TextAttributesKey,
        value: TextAttributes?,
    ): OverrideWriteResult =
        OverrideWrites.write(
            scheme,
            owner,
            SchemeEntry.AttributesEntry(key),
            SchemeValue.AttributesValue(value?.clone()),
        )

    /** Capture a color override without writing the scheme or claiming the key. */
    fun prepareColorOverride(
        scheme: EditorColorsScheme,
        owner: EditorSchemeOwner,
        key: ColorKey,
        value: Color?,
    ): PreparedOverride =
        OverrideWrites.prepare(scheme, owner, SchemeEntry.ColorEntry(key), SchemeValue.ColorValue(value))

    /** Capture an attribute override without writing the scheme or claiming the key. */
    fun prepareAttributeOverride(
        scheme: EditorColorsScheme,
        owner: EditorSchemeOwner,
        key: TextAttributesKey,
        value: TextAttributes?,
    ): PreparedOverride =
        OverrideWrites.prepare(scheme, owner, SchemeEntry.AttributesEntry(key), SchemeValue.AttributesValue(value))

    fun restore(
        scheme: EditorColorsScheme,
        owner: EditorSchemeOwner,
    ) {
        synchronized(lock) {
            checkpoints.prepare()
            hydrate(scheme)
            val schemeStates: Map<SchemeEntry, OverrideState> = states[scheme] ?: return

            var firstFailure: Throwable? = null
            schemeStates.toMap().forEach {
                val failure = restoreEntry(scheme, owner, it.key, it.value) ?: return@forEach
                firstFailure = combineUiFailures(firstFailure, failure)
            }
            if (schemeStates.isEmpty()) states.remove(scheme)
            firstFailure?.let { throw it }
        }
    }

    object Preview {
        /** Apply sample attributes to a detached scheme, respecting ownership of inherited keys. */
        fun copyWithAttributes(
            source: EditorColorsScheme,
            owner: EditorSchemeOwner,
            attributes: Map<TextAttributesKey, TextAttributes>,
            materializedKeys: Set<String>,
        ): EditorColorsScheme =
            synchronized(lock) {
                val copy = source.clone() as EditorColorsScheme
                check(copy !== source) { "The preview requires a detached color scheme" }
                val protectedKeys = restoreOwnedAttributes(source, copy, owner)
                for ((key, value) in attributes) {
                    val name = key.externalName
                    if (name !in materializedKeys || name !in protectedKeys) copy.setAttributes(key, value)
                }
                copy
            }

        private fun restoreOwnedAttributes(
            source: EditorColorsScheme,
            copy: EditorColorsScheme,
            owner: EditorSchemeOwner,
        ): Set<String> {
            val protectedKeys = mutableSetOf<String>()
            val remembered = states[source].orEmpty()
            val entries = remembered.keys.asSequence() + OverrideMetadata.entries(source)
            for (entry in entries.filterIsInstance<SchemeEntry.AttributesEntry>().distinct()) {
                val state = remembered[entry] ?: OverrideMetadata.read(source, entry) ?: continue
                if (state is OverrideState.Owned && state.owner == owner && read(source, entry) == state.lastWritten) {
                    writeValue(copy, entry, state.original)
                } else {
                    protectedKeys += entry.key.externalName
                }
            }
            return protectedKeys
        }
    }

    fun observeElementEnabled(
        id: AccentElementId,
        isEnabled: Boolean,
        schemes: () -> Iterable<EditorColorsScheme>,
    ) {
        synchronized(lock) {
            checkpoints.observeEnabled(id, isEnabled)
            val wasEnabled = elementEnabled.put(id, isEnabled)
            if (wasEnabled == false && isEnabled) {
                rearm(EditorSchemeOwner.Element(id), schemes())
            }
        }
    }

    fun reset() {
        synchronized(lock) {
            states.clear()
            elementEnabled.clear()
            checkpoints.reset()
        }
    }

    internal class SchemeCheckpoints {
        private val pending = mutableListOf<AccentCheckpoint>()
        private var refresh: RefreshCheckpoint? = null
        private val receipts = mutableListOf<EntryCheckpoint>()
        private var boundScope: AccentApplyScope? = null
        private var boundSegment: AccentApplyScope.Segment? = null
        private var target: EditorColorsScheme? = null

        fun prepare() {
            val scope = activeScope()
            scope?.checkWritable()
            if (pending.isNotEmpty()) {
                if (scope == null) restorePending() else scope.recover(::restorePending)
            }
            if (scope == null) return
            if (boundScope !== scope) {
                boundScope = scope
                receipts.clear()
                target = AyuEditorSchemeScope.activeScheme()
            }
            check(AyuEditorSchemeScope.activeScheme() === target) { "Editor scheme changed during accent application" }
            if (boundSegment !== scope.segment || refresh?.hasPending != true) {
                boundSegment = scope.segment
                refresh = RefreshCheckpoint(target).also(scope::record)
            }
        }

        fun retain(checkpoint: AccentCheckpoint) {
            if (checkpoint.hasPending && checkpoint !in pending) pending += checkpoint
        }

        fun reset() {
            pending.clear()
            receipts.clear()
            boundScope = null
            boundSegment = null
            target = null
            refresh = null
        }

        private fun restorePending() = restoreAccentCheckpoints(pending)

        fun blocksClaim(
            scheme: EditorColorsScheme,
            blockedBy: List<AccentCheckpoint>,
        ): Boolean = blockedBy.any { it is EntryCheckpoint && it.scheme === scheme && it.hasPending }

        fun observeEnabled(
            id: AccentElementId,
            enabled: Boolean,
        ) {
            prepare()
            val scope = activeScope() ?: return
            scope.record(EnabledCheckpoint(id, elementEnabled[id], enabled))
        }

        private fun activeScope(): AccentApplyScope? =
            if (SwingUtilities.isEventDispatchThread()) AccentApplyScope.active?.takeUnless { it.isCommitted } else null

        fun mutate(
            scheme: EditorColorsScheme,
            entry: SchemeEntry,
            desired: CheckpointEntry,
            mode: MutationMode = MutationMode.IMMEDIATE,
        ): Boolean {
            val scope = activeScope()
            scope?.checkWritable()
            val previous = receipts.lastOrNull { it.scheme === scheme && it.entry == entry && it.isUnsettled }
            if (scope != null && previous?.permitsWrite() == false) return false
            val checkpoint = scope?.let { EntryCheckpoint(scheme, entry, snapshotEntry(scheme, entry), refresh) }
            if (checkpoint != null) {
                scope.record(checkpoint)
                receipts += checkpoint
            }
            val components = writeOrder(mode, scope != null, desired.overrideState)
            for (component in components) {
                if (scope != null) prepare()
                if (checkpoint == null) {
                    writeComponent(scheme, entry, desired, component)
                } else if (!checkpoint.write(desired, component)) {
                    return false
                }
            }
            if (scope != null) prepare()
            return true
        }

        // An interrupted journaled metadata write must leave the previous live owner usable.
        private fun writeOrder(
            mode: MutationMode,
            scoped: Boolean,
            state: OverrideState?,
        ): List<RestoreComponent> =
            when (mode) {
                MutationMode.PREPARED_OWNERSHIP ->
                    listOf(RestoreComponent.METADATA, RestoreComponent.OWNERSHIP)
                MutationMode.PREPARED_VALUE ->
                    listOf(RestoreComponent.METADATA, RestoreComponent.OWNERSHIP, RestoreComponent.VALUE)
                MutationMode.IMMEDIATE ->
                    if (scoped && state is OverrideState.Owned) {
                        listOf(RestoreComponent.OWNERSHIP, RestoreComponent.METADATA, RestoreComponent.VALUE)
                    } else {
                        RestoreComponent.entries
                    }
            }

        enum class MutationMode { IMMEDIATE, PREPARED_VALUE, PREPARED_OWNERSHIP }

        private inner class RefreshCheckpoint(
            private val capturedTarget: EditorColorsScheme?,
        ) : AccentCheckpoint {
            private var needsRefresh = false
            override var hasPending = true
                private set

            fun markChanged() {
                needsRefresh = true
            }

            override fun restore(blockedBy: List<AccentCheckpoint>) {
                if (AyuEditorSchemeScope.activeScheme() !== capturedTarget) {
                    commit()
                    return
                }
                if (needsRefresh) {
                    EditorSchemeChange.publish()
                    needsRefresh = false
                }
                if (blockedBy.none { it is EntryCheckpoint && it.hasPending }) commit()
            }

            override fun commit() {
                hasPending = false
                needsRefresh = false
            }

            override fun retain() = this@SchemeCheckpoints.retain(this)
        }

        private class EnabledCheckpoint(
            private val id: AccentElementId,
            private val previous: Boolean?,
            private val expected: Boolean,
        ) : AccentCheckpoint {
            override var hasPending = true
                private set

            override fun restore(blockedBy: List<AccentCheckpoint>) {
                if (elementEnabled[id] == expected) {
                    if (previous == null) elementEnabled.remove(id) else elementEnabled[id] = previous
                }
                commit()
            }

            override fun commit() {
                hasPending = false
            }

            override fun retain() = Unit
        }

        private inner class EntryCheckpoint(
            val scheme: EditorColorsScheme,
            val entry: SchemeEntry,
            private val original: CheckpointEntry,
            private val notifier: RefreshCheckpoint?,
        ) : AccentCheckpoint {
            private var expected = original
            private var beforeWrite: CheckpointEntry? = null
            private val capturedTarget = this@SchemeCheckpoints.target
            private var state = EntryState.OWNED
            override val hasPending: Boolean
                get() = state == EntryState.OWNED || state == EntryState.RELINQUISHING
            val isUnsettled: Boolean
                get() = state != EntryState.RESTORED

            fun permitsWrite(): Boolean = state == EntryState.OWNED && observe()

            fun write(
                desired: CheckpointEntry,
                component: RestoreComponent,
            ): Boolean {
                if (!observe()) return false
                val updated = expected.restoring(component, desired)
                if (expected == updated) {
                    beforeWrite = null
                    return true
                }
                beforeWrite = expected
                expected = updated
                writeComponent(scheme, entry, expected, component)
                if (!observe()) return false
                check(expected == updated) { "Editor setter did not update ${entry.metadataKey}" }
                beforeWrite = null
                return true
            }

            private fun observe(): Boolean {
                when (val current = snapshotEntry(scheme, entry)) {
                    expected -> Unit
                    beforeWrite -> expected = current
                    else -> relinquish()
                }
                return state == EntryState.OWNED
            }

            private fun relinquish() {
                if (AyuEditorSchemeScope.activeScheme() !== capturedTarget) {
                    commit()
                    return
                }
                state = EntryState.RELINQUISHING
                with(snapshotEntry(scheme, entry)) {
                    val owner = overrideState?.owner ?: return@with
                    if (overrideState != expected.overrideState && overrideState != beforeWrite?.overrideState) {
                        return@with
                    }
                    val released = OverrideState.Relinquished(owner)
                    expected = expected.copy(overrideState = released)
                    writeComponent(scheme, entry, expected, RestoreComponent.OWNERSHIP)
                    if (metadataValue == expected.metadataValue || metadataValue == beforeWrite?.metadataValue) {
                        val encoded = OverrideCodec.encode(released)
                        beforeWrite = expected.copy(metadataValue = metadataValue)
                        expected = expected.copy(metadataValue = encoded)
                        if (metadataValue != encoded) writeComponent(scheme, entry, expected, RestoreComponent.METADATA)
                    }
                }
                state = EntryState.RELINQUISHED
            }

            override fun restore(blockedBy: List<AccentCheckpoint>) {
                synchronized(lock) {
                    if (!hasPending) return
                    if (AyuEditorSchemeScope.activeScheme() !== capturedTarget) {
                        commit()
                        return
                    }
                    check(
                        blockedBy.none {
                            it is EntryCheckpoint &&
                                it.scheme === scheme &&
                                it.entry == entry &&
                                it.hasPending
                        },
                    ) {
                        "Editor restoration blocked by a newer write: ${entry.metadataKey}"
                    }
                    if (state == EntryState.RELINQUISHING) {
                        relinquish()
                        return
                    }
                    for (component in RestoreComponent.entries) {
                        if (AyuEditorSchemeScope.activeScheme() !== capturedTarget) {
                            commit()
                            return
                        }
                        if (!restoreComponent(component)) return
                    }
                    commit()
                }
            }

            private fun restoreComponent(component: RestoreComponent): Boolean {
                val previousValue = snapshotEntry(scheme, entry).directValue
                return try {
                    write(original, component)
                } finally {
                    if (component == RestoreComponent.VALUE &&
                        snapshotEntry(scheme, entry).directValue != previousValue
                    ) {
                        notifier?.markChanged()
                    }
                }
            }

            override fun commit() {
                if (state != EntryState.RELINQUISHED) state = EntryState.RESTORED
            }

            override fun retain() {
                this@SchemeCheckpoints.retain(this)
            }
        }

        private enum class EntryState { OWNED, RELINQUISHING, RELINQUISHED, RESTORED }

        fun sealPreview(checkpoint: SchemeCheckpoint): PreviewCheckpoint =
            synchronized(lock) {
                PreviewCheckpoint(
                    checkpoint,
                    checkpoint.entries.keys
                        .associateWith { snapshotEntry(checkpoint.scheme, it) }
                        .toMutableMap(),
                    checkpoint.entries.keys.toMutableSet(),
                )
            }

        fun restorePreviews(checkpoints: List<PreviewCheckpoint>): PreviewRestoreAttempt =
            synchronized(lock) { PreviewRestoration().restore(checkpoints) }

        fun capture(
            scheme: EditorColorsScheme,
            owner: EditorSchemeOwner,
            entries: Set<SchemeEntry>,
        ): SchemeCheckpoint =
            synchronized(lock) {
                hydrate(scheme)
                val owned = states[scheme].orEmpty().filterValues { it.owner == owner }.keys
                SchemeCheckpoint(scheme, (entries + owned).associateWith { snapshotEntry(scheme, it) })
            }

        fun rollback(checkpoint: SchemeCheckpoint): List<RuntimeException> =
            synchronized(lock) {
                val failures = mutableListOf<RuntimeException>()
                val schemeStates = states.getOrPut(checkpoint.scheme) { mutableMapOf() }
                var cancellation: RuntimeException? = null
                checkpoint.entries.forEach {
                    try {
                        failures += restoreCheckpointEntry(checkpoint.scheme, schemeStates, it.key, it.value)
                    } catch (failure: RuntimeException) {
                        if (!failure.isCancellation()) throw failure
                        cancellation = cancellation.record(failure)
                    }
                }
                if (schemeStates.isEmpty()) states.remove(checkpoint.scheme)
                cancellation?.let { cancelled ->
                    failures.forEach(cancelled::addSuppressed)
                    throw cancelled
                }
                failures
            }

        private fun restoreCheckpointEntry(
            scheme: EditorColorsScheme,
            schemeStates: MutableMap<SchemeEntry, OverrideState>,
            entry: SchemeEntry,
            saved: CheckpointEntry,
        ): List<RuntimeException> =
            buildList {
                var cancellation =
                    attemptRestore(this) {
                        writeValue(scheme, entry, saved.directValue)
                    }
                cancellation =
                    attemptRestore(this, cancellation) {
                        val state = saved.overrideState
                        if (state == null) {
                            schemeStates.remove(entry)
                        } else {
                            schemeStates[entry] = state.snapshot()
                        }
                        val metadata = saved.metadataValue
                        if (metadata == null) {
                            scheme.metaProperties.remove(entry.metadataKey)
                        } else {
                            scheme.metaProperties.setProperty(entry.metadataKey, metadata)
                        }
                    }
                cancellation?.let { cancelled ->
                    forEach(cancelled::addSuppressed)
                    throw cancelled
                }
            }

        private fun attemptRestore(
            failures: MutableList<RuntimeException>,
            cancellation: RuntimeException? = null,
            action: () -> Unit,
        ): RuntimeException? =
            try {
                action()
                cancellation
            } catch (failure: RuntimeException) {
                if (failure.isCancellation()) {
                    cancellation.record(failure)
                } else {
                    failures += failure
                    cancellation
                }
            }
    }

    private fun snapshotEntry(
        scheme: EditorColorsScheme,
        entry: SchemeEntry,
    ): CheckpointEntry =
        CheckpointEntry(
            read(scheme, entry, isBaseline = true).snapshot(),
            states[scheme]?.get(entry)?.snapshot(),
            scheme.metaProperties.getProperty(entry.metadataKey),
        )

    /** Restores only a continuous chain of owned preview writes, retaining proven progress for retry. */
    private class PreviewRestoration {
        private val completed = mutableSetOf<PreviewCheckpoint>()
        private val failures = mutableListOf<RuntimeException>()
        private var cancellation: RuntimeException? = null
        private var changed = false

        fun restore(checkpoints: List<PreviewCheckpoint>): PreviewRestoreAttempt {
            if (attempt { validateChain(checkpoints) }) {
                val blocked = IdentityHashMap<EditorColorsScheme, MutableSet<SchemeEntry>>()
                checkpoints.asReversed().forEach { checkpoint ->
                    val keys = checkpoint.original.entries.keys
                    val blockedEntries = blocked.getOrPut(checkpoint.original.scheme) { mutableSetOf() }
                    if (keys.any { it in blockedEntries }) {
                        failures +=
                            IllegalStateException("Syntax preview restore is blocked by an incomplete newer preview")
                        blockedEntries += keys
                    } else if (restoreCheckpoint(checkpoint)) {
                        completed += checkpoint
                    } else {
                        blockedEntries += keys
                    }
                }
            }
            return PreviewRestoreAttempt(completed.toSet(), failures.toList(), cancellation, changed)
        }

        private fun validateChain(checkpoints: List<PreviewCheckpoint>) {
            val projected = IdentityHashMap<EditorColorsScheme, MutableMap<SchemeEntry, CheckpointEntry>>()
            checkpoints.asReversed().forEach { checkpoint ->
                val scheme = checkpoint.original.scheme
                val entries = projected.getOrPut(scheme) { mutableMapOf() }
                checkpoint.original.entries.forEach {
                    val entry = it.key
                    val observed = entries.getOrPut(entry) { snapshotEntry(scheme, entry) }
                    checkOwned(entry, observed, checkpoint.expected.getValue(entry))
                    entries[entry] = it.value
                }
            }
        }

        private fun restoreCheckpoint(checkpoint: PreviewCheckpoint): Boolean {
            var succeeded = true
            checkpoint.pending.toList().forEach { entry ->
                val restored = restoreEntry(checkpoint, entry)
                if (restored) checkpoint.pending.remove(entry) else succeeded = false
            }
            return succeeded
        }

        private fun restoreEntry(
            checkpoint: PreviewCheckpoint,
            entry: SchemeEntry,
        ): Boolean {
            var succeeded = true
            for (component in RestoreComponent.entries) {
                if (!restoreComponent(checkpoint, entry, component)) succeeded = false
            }
            return succeeded
        }

        private fun restoreComponent(
            checkpoint: PreviewCheckpoint,
            entry: SchemeEntry,
            component: RestoreComponent,
        ): Boolean {
            val scheme = checkpoint.original.scheme
            val expected = checkpoint.expected.getValue(entry)
            val desired = expected.restoring(component, checkpoint.original.entries.getValue(entry))
            if (!attempt { checkOwned(entry, snapshotEntry(scheme, entry), expected) }) return false
            if (expected == desired) return true
            val written = attempt { writeComponent(scheme, entry, desired, component) }
            val verified =
                attempt {
                    val observed = snapshotEntry(scheme, entry)
                    if (observed == desired) {
                        checkpoint.expected[entry] = desired
                        changed = true
                    } else {
                        checkOwned(entry, observed, expected)
                        check(!written) { "Syntax preview restore did not update ${entry.metadataKey}" }
                    }
                }
            return written && verified
        }

        private fun attempt(action: () -> Unit): Boolean =
            try {
                action()
                true
            } catch (failure: RuntimeException) {
                if (failure.isCancellation()) cancellation = cancellation.record(failure) else failures += failure
                false
            }

        private fun checkOwned(
            entry: SchemeEntry,
            observed: CheckpointEntry,
            expected: CheckpointEntry,
        ) {
            check(
                observed == expected,
            ) { "Syntax preview restore conflicts with current state for ${entry.metadataKey}" }
        }
    }

    private enum class RestoreComponent { VALUE, OWNERSHIP, METADATA }

    private fun CheckpointEntry.restoring(
        component: RestoreComponent,
        saved: CheckpointEntry,
    ): CheckpointEntry =
        when (component) {
            RestoreComponent.VALUE -> copy(directValue = saved.directValue.snapshot())
            RestoreComponent.OWNERSHIP -> copy(overrideState = saved.overrideState?.snapshot())
            RestoreComponent.METADATA -> copy(metadataValue = saved.metadataValue)
        }

    private fun writeComponent(
        scheme: EditorColorsScheme,
        entry: SchemeEntry,
        desired: CheckpointEntry,
        component: RestoreComponent,
    ) {
        when (component) {
            RestoreComponent.VALUE -> writeValue(scheme, entry, desired.directValue)
            RestoreComponent.OWNERSHIP -> {
                val state = desired.overrideState
                if (state == null) {
                    states[scheme]?.remove(entry)
                    if (states[scheme]?.isEmpty() == true) states.remove(scheme)
                } else {
                    states.getOrPut(scheme) { mutableMapOf() }[entry] = state.snapshot()
                }
            }
            RestoreComponent.METADATA -> {
                val metadata = desired.metadataValue
                if (metadata == null) {
                    scheme.metaProperties.remove(entry.metadataKey)
                } else {
                    scheme.metaProperties.setProperty(entry.metadataKey, metadata)
                }
            }
        }
    }

    private object OverrideWrites {
        fun prepare(
            scheme: EditorColorsScheme,
            owner: EditorSchemeOwner,
            entry: SchemeEntry,
            value: SchemeValue,
        ): PreparedOverride =
            synchronized(lock) {
                prepareChange(scheme, owner, entry) { before -> planOverride(owner, value, before) }
                    ?: PreparedOverride(null) { OverrideWriteResult.SKIPPED }
            }

        fun prepareRestore(
            scheme: AbstractColorsScheme,
            owner: EditorSchemeOwner,
            rearm: Boolean,
        ): List<PreparedOverride> =
            synchronized(lock) {
                val observationMode = if (rearm) ObservationMode.REARM else ObservationMode.PREPARED
                knownEntries(scheme)
                    .mapNotNull { entry ->
                        prepareChange(scheme, owner, entry, observationMode) { before ->
                            planRestore(owner, before, rearm)
                        }
                    }.toList()
            }

        fun prepareSyntaxAttributes(
            scheme: AbstractColorsScheme,
            attributes: Map<TextAttributesKey, TextAttributes>,
            materializedKeys: Set<String>,
        ): List<PreparedOverride> =
            synchronized(lock) {
                val owner = EditorSchemeOwner.Syntax
                val retired =
                    knownEntries(scheme)
                        .filterIsInstance<SchemeEntry.AttributesEntry>()
                        .filter { it.key !in attributes }
                        .mapNotNull { entry ->
                            prepareChange(scheme, owner, entry, ObservationMode.SYNTAX) { before ->
                                planRestore(owner, before, rearm = true)
                            }
                        }
                val selected =
                    attributes.asSequence().mapNotNull {
                        val entry = SchemeEntry.AttributesEntry(it.key)
                        val value = SchemeValue.AttributesValue(it.value)
                        prepareChange(scheme, owner, entry, ObservationMode.SYNTAX) { before ->
                            if (entry.key.externalName in materializedKeys) {
                                planOverride(owner, value, before).takeIf { plan -> plan.desired != null }
                            } else {
                                planSyntaxBaseline(value, before)
                            }
                        }
                    }
                (retired + selected).toList()
            }

        private fun knownEntries(scheme: AbstractColorsScheme): Sequence<SchemeEntry> =
            (states[scheme].orEmpty().keys.asSequence() + OverrideMetadata.entries(scheme)).distinct()

        private fun planSyntaxBaseline(
            value: SchemeValue.AttributesValue,
            before: OverrideObservation,
        ): OverridePlan? {
            val state = before.state
            val replacesBaseline =
                state == null || (state is OverrideState.Owned && state.lastWritten == before.directValue)
            return if (replacesBaseline) {
                OverridePlan(CheckpointEntry(value.snapshot(), null, null), OverrideWriteResult.APPLIED)
            } else {
                planRestore(EditorSchemeOwner.Syntax, before, rearm = true)
            }
        }

        private fun prepareChange(
            scheme: EditorColorsScheme,
            owner: EditorSchemeOwner,
            entry: SchemeEntry,
            observationMode: ObservationMode = ObservationMode.PREPARED,
            decide: (OverrideObservation) -> OverridePlan?,
        ): PreparedOverride? {
            val before = observeOverride(scheme, owner, entry, observationMode)
            val persistence = scheme as? AbstractColorsScheme
            if (persistence != null && before.metadata != before.state?.let(OverrideCodec::encode)) return null
            val plan = decide(before) ?: return null
            val recovery = if (persistence != null) captureRecovery(entry, before, plan) else null
            val liveAttributes = recovery?.let { captureLiveAttributes(entry, owner, before, plan, it) }
            val mode =
                when {
                    recovery == null -> SchemeCheckpoints.MutationMode.IMMEDIATE
                    recovery.before.directValue == recovery.written.directValue &&
                        liveAttributes?.changesValue != true ->
                        SchemeCheckpoints.MutationMode.PREPARED_OWNERSHIP
                    else -> SchemeCheckpoints.MutationMode.PREPARED_VALUE
                }
            return PreparedOverride(recovery, liveAttributes) {
                synchronized(lock) {
                    checkpoints.prepare()
                    val metadata = scheme.metaProperties.getProperty(entry.metadataKey)
                    val unchanged =
                        metadata == before.metadata &&
                            observeOverride(
                                scheme,
                                owner,
                                entry,
                                mode = observationMode,
                                metadata = metadata,
                            ) == before
                    if (unchanged) {
                        if (recovery != null && recovery.before != recovery.written) {
                            persistence?.setSaveNeeded(true)
                        }
                        applyOverride(scheme, entry, before.state, plan, mode)
                    } else {
                        OverrideWriteResult.SKIPPED
                    }
                }
            }
        }

        private fun planRestore(
            owner: EditorSchemeOwner,
            before: OverrideObservation,
            rearm: Boolean,
        ): OverridePlan? {
            val state = before.state ?: return null
            if (state.owner != owner || (!rearm && state is OverrideState.Relinquished)) return null
            val current = CheckpointEntry(checkNotNull(before.directValue), state, before.metadata)
            val restored =
                when (state) {
                    is OverrideState.Owned -> {
                        val stillOwned =
                            matchesOwnedValue(state, current.directValue) &&
                                matchesOwnedValue(state, before.effectiveValue)
                        restoredEntry(state, current, stillOwned)
                    }
                    is OverrideState.Relinquished -> current
                }
            val desired =
                if (rearm && restored.overrideState is OverrideState.Relinquished) {
                    restored.copy(overrideState = null, metadataValue = null)
                } else {
                    restored
                }
            val result =
                if (desired.overrideState == null) OverrideWriteResult.APPLIED else OverrideWriteResult.RELINQUISHED
            return OverridePlan(desired, result)
        }

        fun restoredEntry(
            state: OverrideState.Owned,
            current: CheckpointEntry,
            stillOwned: Boolean,
        ): CheckpointEntry {
            if (stillOwned) {
                val original = state.original.snapshot()
                val value =
                    if (state.owner == EditorSchemeOwner.Vcs) {
                        restoreVcsBackground(original, current.directValue)
                    } else {
                        original
                    }
                return CheckpointEntry(value, null, null)
            }
            val relinquished = OverrideState.Relinquished(state.owner)
            return current.copy(overrideState = relinquished, metadataValue = OverrideCodec.encode(relinquished))
        }

        fun restoreVcsBackground(
            original: SchemeValue,
            current: SchemeValue,
        ): SchemeValue {
            val restored = copyVcsBackground(original, current) ?: return original
            val serialized = OverrideCodec.encodeValue(restored)
            return if (serialized == OverrideCodec.encodeValue(original)) restored else original
        }

        fun matchesVcsStyle(
            expected: SchemeValue,
            live: SchemeValue,
        ): Boolean = expected == live || copyVcsBackground(expected, live) == expected

        private fun copyVcsBackground(
            original: SchemeValue,
            current: SchemeValue,
        ): SchemeValue.AttributesValue? {
            val source = (original as? SchemeValue.AttributesValue)?.value ?: return null
            val live = (current as? SchemeValue.AttributesValue)?.value ?: return null
            return SchemeValue.AttributesValue(live.clone().apply { backgroundColor = source.backgroundColor })
        }

        private fun matchesOwnedValue(
            state: OverrideState.Owned,
            actual: SchemeValue?,
        ): Boolean {
            val expected = state.lastWritten
            if (actual == expected) return true
            return state.owner == EditorSchemeOwner.Vcs &&
                (state.original as? SchemeValue.AttributesValue)?.value != null &&
                actual is SchemeValue.AttributesValue &&
                expected is SchemeValue.AttributesValue &&
                OverrideCodec.encodeValue(actual) == OverrideCodec.encodeValue(expected)
        }

        private fun captureRecovery(
            entry: SchemeEntry,
            before: OverrideObservation,
            plan: OverridePlan,
        ): Recovery.Record? {
            val written =
                plan.desired?.run {
                    Recovery.Cell(OverrideCodec.encodeValue(directValue), metadataValue)
                } ?: return null
            return Recovery.Record(
                entry.metadataKey,
                Recovery.Cell(OverrideCodec.encodeValue(checkNotNull(before.directValue)), before.metadata),
                written,
            )
        }

        private fun captureLiveAttributes(
            entry: SchemeEntry,
            owner: EditorSchemeOwner,
            before: OverrideObservation,
            plan: OverridePlan,
            record: Recovery.Record,
        ): Recovery.LiveAttributes? {
            if (entry !is SchemeEntry.AttributesEntry || owner !is EditorSchemeOwner.Element) return null
            val original = CheckpointEntry(checkNotNull(before.directValue), before.state, before.metadata)
            val written = checkNotNull(plan.desired)
            if (roundTrips(original, record.before) && roundTrips(written, record.written)) return null
            return Recovery.LiveAttributes(original, written)
        }

        private fun roundTrips(
            live: CheckpointEntry,
            serialized: Recovery.Cell,
        ): Boolean =
            live.directValue == OverrideCodec.decodeValue(serialized.directValue) &&
                live.overrideState == OverrideMetadata.decode(serialized.metadata)

        fun write(
            scheme: EditorColorsScheme,
            owner: EditorSchemeOwner,
            entry: SchemeEntry,
            value: SchemeValue,
        ): OverrideWriteResult =
            synchronized(lock) {
                checkpoints.prepare()
                val before = observeOverride(scheme, owner, entry)
                applyOverride(scheme, entry, before.state, planOverride(owner, value, before))
            }

        private data class OverrideObservation(
            val state: OverrideState?,
            val metadata: String?,
            val directValue: SchemeValue?,
            val effectiveValue: SchemeValue?,
        )

        private data class OverridePlan(
            val desired: CheckpointEntry?,
            val result: OverrideWriteResult,
        )

        private enum class ObservationMode { IMMEDIATE, PREPARED, REARM, SYNTAX }

        private fun observeOverride(
            scheme: EditorColorsScheme,
            owner: EditorSchemeOwner,
            entry: SchemeEntry,
            mode: ObservationMode = ObservationMode.IMMEDIATE,
            metadata: String? = scheme.metaProperties.getProperty(entry.metadataKey),
        ): OverrideObservation {
            val state = states[scheme]?.get(entry)?.snapshot() ?: OverrideMetadata.decode(metadata)
            val ownedByCaller = state is OverrideState.Owned && state.owner == owner
            val rearmMarker = (mode == ObservationMode.REARM || mode == ObservationMode.SYNTAX) && state?.owner == owner
            val directValue =
                if (state == null || ownedByCaller || rearmMarker) {
                    read(scheme, entry, isBaseline = true).snapshot()
                } else {
                    null
                }
            val inherited = directValue == SchemeValue.InheritedColor || directValue == SchemeValue.InheritedAttributes
            val observeEffective = ownedByCaller || (mode != ObservationMode.IMMEDIATE && inherited)
            return OverrideObservation(
                state,
                metadata,
                directValue,
                effectiveValue =
                    when {
                        // Another Syntax write can change a fallback without changing this entry's direct value.
                        mode == ObservationMode.SYNTAX -> directValue
                        observeEffective -> read(scheme, entry)
                        else -> null
                    },
            )
        }

        private fun planOverride(
            owner: EditorSchemeOwner,
            value: SchemeValue,
            before: OverrideObservation,
        ): OverridePlan {
            val next =
                when (val state = before.state) {
                    null -> OverrideState.Owned(owner, checkNotNull(before.directValue), value.snapshot())
                    is OverrideState.Relinquished -> return OverridePlan(null, OverrideWriteResult.RELINQUISHED)
                    is OverrideState.Owned -> {
                        if (state.owner != owner) return OverridePlan(null, OverrideWriteResult.SKIPPED)
                        if (matchesOwnedValue(state, before.effectiveValue)) {
                            state.copy(lastWritten = value.snapshot())
                        } else {
                            OverrideState.Relinquished(owner)
                        }
                    }
                }
            val directValue = (next as? OverrideState.Owned)?.lastWritten ?: checkNotNull(before.directValue)
            val desired = CheckpointEntry(directValue, next, OverrideCodec.encode(next))
            val result =
                if (next is OverrideState.Owned) OverrideWriteResult.APPLIED else OverrideWriteResult.RELINQUISHED
            return OverridePlan(desired, result)
        }

        private fun applyOverride(
            scheme: EditorColorsScheme,
            entry: SchemeEntry,
            previousState: OverrideState?,
            plan: OverridePlan,
            mode: SchemeCheckpoints.MutationMode = SchemeCheckpoints.MutationMode.IMMEDIATE,
        ): OverrideWriteResult {
            if (previousState != null) {
                states.getOrPut(scheme) { mutableMapOf() }.putIfAbsent(entry, previousState)
            }
            if (plan.result == OverrideWriteResult.SKIPPED) {
                val existingOwner = previousState?.owner
                log.warn("Skipping editor scheme override because $entry is already owned by $existingOwner")
            }
            val desired = plan.desired ?: return plan.result
            return if (checkpoints.mutate(scheme, entry, desired, mode)) {
                plan.result
            } else {
                OverrideWriteResult.RELINQUISHED
            }
        }
    }

    private fun read(
        scheme: EditorColorsScheme,
        entry: SchemeEntry,
        isBaseline: Boolean = false,
    ): SchemeValue {
        if (isBaseline && scheme is AbstractColorsScheme) {
            return when (entry) {
                is SchemeEntry.ColorEntry -> {
                    val direct = scheme.directlyDefinedColors[entry.key]
                    when {
                        direct == null || direct === AbstractColorsScheme.INHERITED_COLOR_MARKER ->
                            SchemeValue.InheritedColor
                        direct === AbstractColorsScheme.NULL_COLOR_MARKER -> SchemeValue.ColorValue(null)
                        else -> SchemeValue.ColorValue(direct)
                    }
                }

                is SchemeEntry.AttributesEntry -> {
                    val direct = scheme.directlyDefinedAttributes[entry.key.externalName]
                    if (direct == null || direct === AbstractColorsScheme.INHERITED_ATTRS_MARKER) {
                        SchemeValue.InheritedAttributes
                    } else {
                        SchemeValue.AttributesValue(direct.clone())
                    }
                }
            }
        }
        return when (entry) {
            is SchemeEntry.ColorEntry -> SchemeValue.ColorValue(scheme.getColor(entry.key))
            is SchemeEntry.AttributesEntry ->
                SchemeValue.AttributesValue(
                    scheme.getAttributes(entry.key)?.clone(),
                )
        }
    }

    private fun writeValue(
        scheme: EditorColorsScheme,
        entry: SchemeEntry,
        value: SchemeValue,
    ) {
        when (entry) {
            is SchemeEntry.ColorEntry ->
                when (value) {
                    is SchemeValue.ColorValue -> scheme.setColor(entry.key, value.value)
                    is SchemeValue.InheritedColor ->
                        scheme.setColor(entry.key, AbstractColorsScheme.INHERITED_COLOR_MARKER)
                    else -> error("Editor scheme entry and value types must match")
                }

            is SchemeEntry.AttributesEntry ->
                when (value) {
                    is SchemeValue.AttributesValue -> scheme.setAttributes(entry.key, value.value?.clone())
                    is SchemeValue.InheritedAttributes ->
                        scheme.setAttributes(entry.key, AbstractColorsScheme.INHERITED_ATTRS_MARKER)
                    else -> error("Editor scheme entry and value types must match")
                }
        }
    }

    fun rearm(
        owner: EditorSchemeOwner,
        schemes: Iterable<EditorColorsScheme>,
        activeAttributes: Map<EditorColorsScheme, Set<String>> = emptyMap(),
    ) {
        synchronized(lock) {
            checkpoints.prepare()
            schemes.forEach(::hydrate)
            val isTargeted = activeAttributes.isNotEmpty()
            for (scheme in states.keys.toList()) {
                if (isTargeted && scheme !in activeAttributes) continue
                val schemeStates: Map<SchemeEntry, OverrideState> = states[scheme].orEmpty()
                schemeStates.toMap().forEach {
                    val entry = it.key
                    val state = it.value
                    val activeKeyNames = activeAttributes[scheme]
                    val shouldRemove =
                        state is OverrideState.Relinquished &&
                            state.owner == owner &&
                            (
                                activeKeyNames == null ||
                                    entry !is SchemeEntry.AttributesEntry ||
                                    entry.key.externalName !in activeKeyNames
                            )
                    if (shouldRemove) {
                        checkpoints.mutate(
                            scheme,
                            entry,
                            snapshotEntry(scheme, entry).copy(
                                overrideState = null,
                                metadataValue = null,
                            ),
                        )
                    }
                }
            }
            states.entries.removeIf { it.value.isEmpty() }
        }
    }

    fun hasState(
        scheme: EditorColorsScheme,
        owner: EditorSchemeOwner,
    ): Boolean =
        synchronized(lock) {
            hydrate(scheme)
            states[scheme]?.values?.any { it.owner == owner } == true
        }

    fun inherit(
        target: EditorColorsScheme,
        canonical: EditorColorsScheme,
    ) = synchronized(lock) {
        checkpoints.prepare()
        hydrate(target)
        hydrate(canonical)
        states[canonical].orEmpty().forEach {
            val entry = it.key
            val state = it.value
            if (states[target]?.containsKey(entry) == true) return@forEach
            if (state is OverrideState.Owned && read(target, entry) != state.lastWritten) return@forEach
            val inherited =
                when (state) {
                    is OverrideState.Owned ->
                        state.copy(
                            original = state.original.snapshot(),
                            lastWritten = state.lastWritten.snapshot(),
                        )
                    is OverrideState.Relinquished -> state
                }
            checkpoints.mutate(
                target,
                entry,
                snapshotEntry(target, entry).copy(
                    overrideState = inherited,
                    metadataValue = OverrideCodec.encode(inherited),
                ),
            )
        }
    }

    private fun restoreEntry(
        scheme: EditorColorsScheme,
        owner: EditorSchemeOwner,
        entry: SchemeEntry,
        state: OverrideState,
    ): RuntimeException? {
        if (state.owner != owner || state !is OverrideState.Owned) return null
        return try {
            val current = snapshotEntry(scheme, entry)
            val stillOwned = read(scheme, entry) == state.lastWritten
            val desired = OverrideWrites.restoredEntry(state, current, stillOwned)
            checkpoints.mutate(scheme, entry, desired)
            null
        } catch (exception: RuntimeException) {
            exception
        }
    }

    private fun hydrate(scheme: EditorColorsScheme) {
        OverrideMetadata.entries(scheme).forEach { hydrate(scheme, it) }
    }

    private fun hydrate(
        scheme: EditorColorsScheme,
        entry: SchemeEntry,
    ) {
        val schemeStates = states.getOrPut(scheme) { mutableMapOf() }
        if (entry in schemeStates) return
        OverrideMetadata.read(scheme, entry)?.let { schemeStates[entry] = it }
    }

    private object OverrideMetadata {
        fun entries(scheme: EditorColorsScheme): Sequence<SchemeEntry> =
            scheme.metaProperties
                .stringPropertyNames()
                .asSequence()
                .filter { it.startsWith(METADATA_PREFIX) }
                .mapNotNull { SchemeEntry.fromMetadataKey(it) }

        fun read(
            scheme: EditorColorsScheme,
            entry: SchemeEntry,
        ): OverrideState? = decode(scheme.metaProperties.getProperty(entry.metadataKey))

        fun decode(value: String?): OverrideState? = value?.takeIf { it.contains(';') }?.let(OverrideCodec::decode)
    }

    internal sealed interface SchemeEntry {
        val metadataKey: String

        data class ColorEntry(
            val key: ColorKey,
        ) : SchemeEntry {
            override val metadataKey = "$METADATA_PREFIX$COLOR_KIND.${key.externalName}"
        }

        data class AttributesEntry(
            val key: TextAttributesKey,
        ) : SchemeEntry {
            override val metadataKey = "$METADATA_PREFIX$ATTRIBUTES_KIND.${key.externalName}"
        }

        companion object {
            fun fromMetadataKey(key: String): SchemeEntry? {
                val encoded = key.removePrefix(METADATA_PREFIX)
                val kind = encoded.substringBefore('.')
                val name = encoded.substringAfter('.', missingDelimiterValue = "")
                if (name.isEmpty()) return null
                return when (kind) {
                    COLOR_KIND -> ColorEntry(ColorKey.find(name))
                    ATTRIBUTES_KIND -> AttributesEntry(TextAttributesKey.find(name))
                    else -> null
                }
            }
        }
    }

    internal sealed interface SchemeValue {
        fun snapshot(): SchemeValue

        data class ColorValue(
            val value: Color?,
        ) : SchemeValue {
            override fun snapshot(): SchemeValue = this
        }

        data class AttributesValue(
            val value: TextAttributes?,
        ) : SchemeValue {
            override fun snapshot(): SchemeValue = AttributesValue(value?.clone())
        }

        data object InheritedColor : SchemeValue {
            override fun snapshot(): SchemeValue = this
        }

        data object InheritedAttributes : SchemeValue {
            override fun snapshot(): SchemeValue = this
        }
    }

    internal sealed interface OverrideState {
        val owner: EditorSchemeOwner

        data class Owned(
            override val owner: EditorSchemeOwner,
            val original: SchemeValue,
            val lastWritten: SchemeValue,
        ) : OverrideState

        data class Relinquished(
            override val owner: EditorSchemeOwner,
        ) : OverrideState
    }

    private fun OverrideState.snapshot(): OverrideState =
        when (this) {
            is OverrideState.Owned ->
                copy(
                    original = original.snapshot(),
                    lastWritten = lastWritten.snapshot(),
                )
            is OverrideState.Relinquished -> this
        }

    private object OverrideCodec {
        fun encode(state: OverrideState): String {
            val owner =
                when (val stateOwner = state.owner) {
                    is EditorSchemeOwner.Element -> "E:${stateOwner.id.name}"
                    EditorSchemeOwner.AlwaysOn -> "A"
                    EditorSchemeOwner.Syntax -> "S"
                    EditorSchemeOwner.Vcs -> "V"
                }
            return when (state) {
                is OverrideState.Owned ->
                    listOf("O", owner, encodeValue(state.original), encodeValue(state.lastWritten))
                        .joinToString(";")
                is OverrideState.Relinquished -> "R;$owner"
            }
        }

        fun decode(encoded: String): OverrideState {
            val parts = encoded.split(';')
            val owner =
                when (val encodedOwner = parts[1]) {
                    "A" -> EditorSchemeOwner.AlwaysOn
                    "S" -> EditorSchemeOwner.Syntax
                    "V" -> EditorSchemeOwner.Vcs
                    else -> EditorSchemeOwner.Element(AccentElementId.valueOf(encodedOwner.removePrefix("E:")))
                }
            return if (parts[0] == "R") {
                OverrideState.Relinquished(owner)
            } else {
                OverrideState.Owned(
                    owner,
                    decodeValue(parts[STATE_PAYLOAD_INDEX]),
                    decodeValue(parts.last()),
                )
            }
        }

        fun encodeValue(value: SchemeValue): String =
            when (value) {
                is SchemeValue.ColorValue -> "C,${value.value?.rgb?.toString().orEmpty()}"
                is SchemeValue.AttributesValue ->
                    value.value?.let { attributes ->
                        val element = Element("attributes")
                        attributes.writeExternal(element)
                        "A,${Base64.getEncoder().encodeToString(JDOMUtil.writeElement(element).encodeToByteArray())}"
                    } ?: "N"
                SchemeValue.InheritedColor -> "IC"
                SchemeValue.InheritedAttributes -> "IA"
            }

        fun decodeValue(encoded: String): SchemeValue =
            when (encoded) {
                "IC" -> SchemeValue.InheritedColor
                "IA" -> SchemeValue.InheritedAttributes
                else -> {
                    when (encoded.first()) {
                        'C' ->
                            SchemeValue.ColorValue(
                                encoded
                                    .substringAfter(',')
                                    .takeIf(String::isNotEmpty)
                                    ?.toInt()
                                    ?.let(::decodeArgb),
                            )
                        'N' -> SchemeValue.AttributesValue(null)
                        else -> {
                            val xml = Base64.getDecoder().decode(encoded.substringAfter(',')).decodeToString()
                            SchemeValue.AttributesValue(TextAttributes(JDOMUtil.load(xml)))
                        }
                    }
                }
            }

        private fun decodeArgb(value: Int): Color {
            val rgbHex = (value and RGB_MASK).toString(HEX_RADIX).padStart(RGB_HEX_LENGTH, '0')
            val alpha = value ushr ALPHA_SHIFT and CHANNEL_MASK
            return ColorUtil.toAlpha(ColorUtil.fromHex(rgbHex), alpha)
        }

        private const val RGB_MASK = 0xFFFFFF
        private const val HEX_RADIX = 16
        private const val RGB_HEX_LENGTH = 6
        private const val ALPHA_SHIFT = 24
        private const val CHANNEL_MASK = 0xFF

        private const val STATE_PAYLOAD_INDEX = 2
    }

    private const val METADATA_PREFIX = "dev.ayuislands.override.v1."
    private const val COLOR_KIND = "color"
    private const val ATTRIBUTES_KIND = "attributes"
}

private fun RuntimeException?.record(next: RuntimeException): RuntimeException {
    val first = this ?: return next
    if (first !== next) first.addSuppressed(next)
    return first
}

private fun RuntimeException.isCancellation(): Boolean =
    this is ProcessCanceledException || this is CancellationException
