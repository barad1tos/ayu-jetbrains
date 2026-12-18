package dev.ayuislands.studio.session

import com.intellij.openapi.editor.colors.EditorColorsScheme
import com.intellij.ui.JBColor
import dev.ayuislands.accent.AccentEditorPalette
import dev.ayuislands.accent.AccentUiInput
import dev.ayuislands.accent.AccentUiKeys
import dev.ayuislands.accent.AccentWriteState
import dev.ayuislands.accent.UiDefaultsCheckpoint
import dev.ayuislands.accent.UiDefaultsOwnership
import dev.ayuislands.accent.UiDefaultsOwnership.PreparedOverride
import dev.ayuislands.accent.UiDefaultsTarget
import dev.ayuislands.accent.UiOverrideValue
import dev.ayuislands.accent.accentUiPalette
import dev.ayuislands.accent.combineUiFailures
import dev.ayuislands.accent.elements.searchResultBackgroundKeys
import dev.ayuislands.accent.registeredChromeElements
import dev.ayuislands.accent.resolveTabUnderlineArc
import dev.ayuislands.accent.runCatchingPreservingCancellation
import dev.ayuislands.accent.uiDefaultsOwner
import dev.ayuislands.glow.GlowTabMode
import dev.ayuislands.studio.model.AcceptancePlan
import dev.ayuislands.studio.model.AcceptanceTrigger
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioProcess
import dev.ayuislands.studio.model.StudioProcessRelation
import dev.ayuislands.studio.model.StudioRuntimeState
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.persistence.NativeFieldIdentity
import dev.ayuislands.studio.persistence.PortableReceipt
import dev.ayuislands.studio.persistence.PreparedToken
import dev.ayuislands.studio.persistence.RecoveryPurpose
import dev.ayuislands.studio.persistence.RestoreStatus
import dev.ayuislands.theme.EditorSchemeOverrides
import dev.ayuislands.theme.EditorSchemeOwner
import kotlinx.coroutines.withContext
import java.awt.Color
import java.util.Locale
import javax.swing.UIDefaults
import javax.swing.UIManager
import kotlin.coroutines.CoroutineContext

internal fun Color.studioAccentHex(): String = "%02X%02X%02X".format(Locale.ROOT, red, green, blue)

private fun accentDefaults(
    selection: StudioAccentUiSelection,
    islandArc: Int?,
    searchBackgrounds: Map<String, Color?>,
): Map<String, UiOverrideValue> =
    buildMap {
        val input = selection.palette
        if (input != null && !selection.geometryOnly) {
            for (entry in accentUiPalette(input).entries) {
                put(entry.key, UiOverrideValue(entry.value?.let { JBColor(Color(it, true), Color(it, true)) }))
            }
            selection.effects?.let { effects ->
                for (entry in accentElementUiColors(effects, input.accent, searchBackgrounds).entries) {
                    put(entry.key, UiOverrideValue(entry.value))
                }
            }
        }
        selection.underlineHeight?.let { height ->
            val arc = resolveTabUnderlineArc(requireNotNull(islandArc))
            // Keep unique raw owners for numeric values while Swing still reads an Int.
            put(AccentUiKeys.TAB_UNDERLINE_HEIGHT, UiOverrideValue(UIDefaults.ActiveValue { height }))
            put(AccentUiKeys.TAB_UNDERLINE_ARC, UiOverrideValue(UIDefaults.ActiveValue { arc }))
        }
    }

internal data class StudioAccentUiSelection(
    val palette: AccentUiInput?,
    val underlineHeight: Int? = null,
    val geometryOnly: Boolean = false,
    val effects: StudioAccentEffects? = null,
    val chromeTint: StudioChromeTint? = null,
)

private const val UI_DEFAULTS = "accent-ui-defaults"

internal interface StudioAccentWrite {
    val resource: String
    val field: String
    val before: Any?
    val planned: Any?

    fun apply(): Boolean

    fun restore(isBlocked: Boolean)

    fun accept()

    fun observe(): AccentWriteState

    fun relinquish()
}

private class DefaultAccentWrite(
    private val prepared: PreparedOverride,
    private val chrome: StudioChromeDefaults?,
) : StudioAccentWrite {
    override val resource = UI_DEFAULTS
    override val field = prepared.observation.key
    override val before = prepared.observation.before
    override val planned get() = prepared.planned

    override fun apply(): Boolean = prepared.apply()

    override fun restore(isBlocked: Boolean) = prepared.restore(isBlocked)

    override fun accept() {
        chrome?.accept(prepared)
        prepared.accept()
    }

    override fun observe(): AccentWriteState = prepared.observe()

    override fun relinquish() = prepared.relinquish()
}

internal class StudioAccentUiOwner(
    private val defaults: UiDefaultsOwnership,
) {
    private val peers = StudioChromePeerOwner()

    fun prepare(
        target: UiDefaultsTarget,
        values: Map<String, UiOverrideValue>,
        keys: Set<String>,
        chrome: StudioChromeDefaults?,
    ): List<StudioAccentWrite> {
        val defaultWrites =
            (keys + chrome?.keys.orEmpty()).sortedBy(values::containsKey).mapNotNull { key ->
                defaults.prepareOverride(key, values[key], UiDefaultsCheckpoint(target))?.let { prepared ->
                    DefaultAccentWrite(prepared, chrome)
                }
            }
        return defaultWrites + chrome?.let { peers.capture(it.peerTints) }.orEmpty()
    }
}

/** Retains prepared Swing writes until the outer Accent transaction settles. */
internal class StudioAccentUiOperation private constructor(
    private val nativeWrites: List<StudioAccentWrite>,
    private val nativeDispatcher: CoroutineContext,
    prepared: List<PortableReceipt>,
) : StudioOwnerOperation {
    override var receipts: StudioList<PortableReceipt> = StudioList(prepared)
        private set

    override suspend fun apply(writes: StudioNativeWrite): Boolean =
        withContext(nativeDispatcher) {
            try {
                for (prepared in nativeWrites) {
                    val qualified =
                        writes.execute(nativeDispatcher) {
                            check(prepared.apply()) {
                                "Prepared Accent surface changed: ${prepared.resource}/${prepared.field}"
                            }
                        }
                    if (!qualified) return@withContext false
                }
                true
            } finally {
                observeReceipts()
            }
        }

    override suspend fun restore(blocked: List<PortableReceipt>): RestoreContinuation =
        withContext(nativeDispatcher) {
            val blockedFields =
                blocked
                    .filterNot { StudioNativeEvidence.isTerminal(it.status) }
                    .mapTo(mutableSetOf()) { it.identity.resource to it.identity.field }
            try {
                var failure: Throwable? = null
                for (index in nativeWrites.indices.reversed()) {
                    if (StudioNativeEvidence.isTerminal(receipts[index].status)) continue
                    val prepared = nativeWrites[index]
                    val problem =
                        runCatchingPreservingCancellation {
                            prepared.restore((prepared.resource to prepared.field) in blockedFields)
                        }.exceptionOrNull()
                    if (problem != null) failure = combineUiFailures(failure, problem)
                }
                failure?.let { throw it }
                RestoreContinuation.COMPLETE
            } finally {
                observeReceipts()
            }
        }

    override suspend fun accept() =
        withContext(nativeDispatcher) {
            nativeWrites.forEach(StudioAccentWrite::accept)
        }

    private fun observeReceipts() {
        receipts =
            StudioList(
                receipts.mapIndexed { index, receipt ->
                    if (StudioNativeEvidence.isTerminal(receipt.status)) return@mapIndexed receipt
                    val prepared = nativeWrites[index]
                    val status =
                        when (prepared.observe()) {
                            AccentWriteState.PREPARED -> RestoreStatus.PENDING
                            AccentWriteState.OWNED -> RestoreStatus.OWNED
                            AccentWriteState.RELINQUISHED -> {
                                prepared.relinquish()
                                RestoreStatus.FOREIGN
                            }
                            AccentWriteState.RESTORED -> RestoreStatus.RESTORED
                        }
                    receipt.copy(status = status)
                },
            )
    }

    companion object {
        suspend fun capture(
            selection: StudioAccentUiSelection,
            observeProcess: () -> StudioProcess,
            transactionId: String,
            nativeDispatcher: CoroutineContext,
            owner: StudioAccentUiOwner,
        ): StudioAccentUiOperation? {
            if (selection.geometryOnly && selection.underlineHeight == null) return null
            val writes =
                withContext(nativeDispatcher) {
                    val target = UiDefaultsTarget()
                    val islandArc = selection.underlineHeight?.let { UIManager.getInt(AccentUiKeys.ISLAND_ARC) }
                    val backgrounds =
                        if (selection.effects?.applies(StudioAccentElement.SEARCH_RESULTS) == true) {
                            searchResultBackgroundKeys.associateWith(UIManager::getColor)
                        } else {
                            emptyMap()
                        }
                    val chrome = selection.chromeTint?.capture(selection.palette?.accent)
                    val values = accentDefaults(selection, islandArc, backgrounds) + chrome?.values.orEmpty()
                    val keys = if (selection.geometryOnly) AccentUiKeys.tabGeometry else AccentUiKeys.managed
                    owner.prepare(target, values, keys, chrome)
                }
            if (writes.isEmpty()) return null

            val process = observeProcess()
            val receiptOwner = ownerToken(transactionId)
            val references = StudioNativeTokens(receiptOwner)

            fun evidence(value: Any?) =
                StudioNativeEvidence.envelope(
                    process,
                    StudioNativeEvidence.reference(value?.let(references::token)),
                )
            val receipts =
                writes.map { prepared ->
                    val field = NativeFieldIdentity(prepared.resource, prepared.field, receiptOwner)
                    PortableReceipt(
                        receiptId(field),
                        EffectOwner.ACCENT,
                        field,
                        evidence(prepared.before),
                        evidence(prepared.planned),
                        RestoreStatus.PENDING,
                    )
                }
            return StudioAccentUiOperation(writes, nativeDispatcher, receipts)
        }

        fun reattach(
            token: PreparedToken,
            receipts: StudioList<PortableReceipt>,
            currentProcess: StudioProcess?,
        ): StudioOwnerOperation? {
            if (receipts.isEmpty()) return null
            val receiptOwner = ownerToken(token.transactionId)
            require(receipts.all { matches(it, receiptOwner) }) {
                "Accent defaults receipt identity does not match the transaction"
            }
            val origin = StudioNativeEvidence.readProcess(receipts.first().before)
            require(
                receipts.all {
                    StudioNativeEvidence.readProcess(it.before) == origin &&
                        StudioNativeEvidence.readProcess(it.lastWritten) == origin
                },
            ) { "Accent defaults receipts disagree on their process" }
            if (receipts.all { StudioNativeEvidence.isTerminal(it.status) }) return RestartedDefaults(receipts)
            if (StudioProcessPolicy.compare(origin, currentProcess) != StudioProcessRelation.DIFFERENT) return null
            return RestartedDefaults(
                StudioList(
                    receipts.map { receipt ->
                        if (StudioNativeEvidence.isTerminal(receipt.status)) {
                            receipt
                        } else {
                            receipt.copy(status = RestoreStatus.RESTORED)
                        }
                    },
                ),
            )
        }

        private fun ownerToken(transactionId: String): String = "accent/$transactionId"

        private fun receiptId(field: NativeFieldIdentity): String =
            "${field.ownerToken}/${field.resource}/${field.field}"

        private fun matches(
            receipt: PortableReceipt,
            owner: String,
        ): Boolean {
            val field = receipt.identity
            val knownSurface =
                when (field.resource) {
                    UI_DEFAULTS ->
                        field.field in AccentUiKeys.managed ||
                            registeredChromeElements().any { field.field in it.tintKeys }
                    CHROME_PEER -> field.field.toLongOrNull()?.let { it > 0 && it.toString() == field.field } == true
                    else -> false
                }
            return receipt.owner == EffectOwner.ACCENT &&
                knownSurface &&
                field.ownerToken == owner &&
                receipt.id == receiptId(field)
        }
    }

    private class RestartedDefaults(
        override val receipts: StudioList<PortableReceipt>,
    ) : StudioOwnerOperation {
        override suspend fun apply(writes: StudioNativeWrite): Boolean =
            error("Cannot apply during Accent defaults recovery")

        override suspend fun restore(blocked: List<PortableReceipt>): RestoreContinuation = RestoreContinuation.COMPLETE

        override suspend fun accept() = Unit
    }
}

internal class StudioAccentObservation(
    val palette: AccentUiInput?,
    val publish: () -> Unit = {},
    val underlineHeight: Int? = null,
    val effects: StudioAccentEffects? = null,
    val chromeTint: StudioChromeTint? = null,
    val isCurrent: () -> Boolean = { true },
)

internal fun interface StudioAccentObservations {
    suspend fun observe(plan: AcceptancePlan.Commit): StudioAccentObservation

    suspend fun restore(
        document: StudioDocument,
        target: StudioTarget,
        purpose: RecoveryPurpose?,
    ) = Unit
}

internal class StudioAccentContextChanged(
    message: String,
) : IllegalStateException(message)

/** Captures the Accent input used by the Swing, editor, and integration effects owned by Apply. */
internal fun StudioApplyLeases.withAccent(
    nativeDispatcher: CoroutineContext,
    observeInput: StudioAccentObservations,
    defaultsOwner: UiDefaultsOwnership = uiDefaultsOwner,
    observeProcess: () -> Result<StudioProcess> = { observeStudioProcess() },
    editorSchemes: StudioEditorSchemes? = null,
): StudioApplyLeases {
    val uiOwner = StudioAccentUiOwner(defaultsOwner)
    return bindNativeOwner(
        EffectOwner.ACCENT,
        acquireOwner = { plan, acquireDelegate ->
            val delegate = acquireDelegate()
            object : StudioApplyLease by delegate {
                private var editor = emptyList<StudioEditorSchemeOperation>()
                private var observation: StudioAccentObservation? = null
                private var indentRainbow: StudioIndentRainbowCapture? = null
                private var codeGlance: StudioCodeGlanceCapture? = null

                override suspend fun qualifies(): Boolean =
                    delegate.qualifies() &&
                        withContext(nativeDispatcher) { observation?.isCurrent?.invoke() != false } &&
                        editor.all { it.qualifies() } &&
                        indentRainbow?.qualifies() != false &&
                        codeGlance?.qualifies() != false

                override suspend fun capture(owner: EffectOwner): StudioOwnerOperation? {
                    if (owner != EffectOwner.ACCENT) return delegate.capture(owner)
                    val observed =
                        withContext(nativeDispatcher) {
                            val candidate = observeInput.observe(plan)
                            if (!candidate.isCurrent()) {
                                throw StudioAccentContextChanged(
                                    "IDE focus, theme, or licence changed during Accent Apply",
                                )
                            }
                            candidate
                        }
                    observation = observed
                    val input = observed.palette
                    val transactionId = plan.document.header.transactionId
                    val process by lazy { observeProcess().getOrThrow() }
                    val defaults =
                        StudioAccentUiOperation.capture(
                            StudioAccentUiSelection(
                                palette = input,
                                underlineHeight = observed.underlineHeight,
                                geometryOnly = plan.route.accentGeometryOnly,
                                effects = observed.effects,
                                chromeTint = observed.chromeTint,
                            ),
                            { process },
                            transactionId,
                            nativeDispatcher,
                            uiOwner,
                        )
                    if (plan.route.accentGeometryOnly) return defaults
                    editor = editorSchemes?.let { captureAccentEditor(plan, observed, nativeDispatcher, it) }.orEmpty()
                    val accentHex = input?.accent?.studioAccentHex()
                    indentRainbow = StudioIndentRainbowCapture.capture(plan, accentHex, nativeDispatcher) { process }
                    codeGlance = StudioCodeGlanceCapture.capture(plan, accentHex, nativeDispatcher) { process }
                    return composeAccent(defaults, StudioEditorSchemeOperation.compose(editor))
                        .withIndependentRollback(indentRainbow?.operation)
                        .withIndependentRollback(codeGlance?.operation)
                }

                override suspend fun settledRuntime(candidate: StudioDocument): StudioRuntimeState {
                    val runtime = delegate.settledRuntime(candidate)
                    val palette = indentRainbow
                    val integrated =
                        if (palette == null) {
                            runtime
                        } else {
                            check(palette.confirmsPalette()) {
                                "The Indent Rainbow palette changed before Apply was accepted"
                            }
                            palette.ownership.publish(runtime)
                        }
                    val explicitEnable = plan.route.integrations.enablesCodeGlance
                    return StudioCodeGlanceCapture.settle(codeGlance, integrated, explicitEnable)
                }

                override suspend fun release(accepted: StudioDocument?) {
                    delegate.release(accepted)
                    if (accepted != null && !plan.route.accentGeometryOnly) {
                        withContext(nativeDispatcher) { observation?.publish?.invoke() }
                    }
                }
            }
        },
        reattach = reattach@{ journal, receipts ->
            val byViewport = receipts.partition(StudioCodeGlanceCapture::captures)
            val byIndent = byViewport.second.partition(StudioIndentRainbowOperation::captures)
            val byScheme =
                byIndent.second.partition { StudioEditorSchemeReceipts.includes(StudioEditorSchemeDomain.ACCENT, it) }
            val viewportReceipts = byViewport.first
            val indentReceipts = byIndent.first
            val editorReceipts = byScheme.first
            val defaultsReceipts = byScheme.second
            val defaults =
                if (defaultsReceipts.isEmpty()) {
                    null
                } else {
                    StudioAccentUiOperation.reattach(
                        journal.token,
                        StudioList(defaultsReceipts),
                        observeProcess().getOrNull(),
                    ) ?: return@reattach null
                }
            val editor =
                if (editorReceipts.isEmpty()) {
                    null
                } else {
                    val schemes = editorSchemes ?: return@reattach null
                    StudioEditorSchemeOperation.reattachRegistered(
                        StudioEditorSchemeDomain.ACCENT,
                        journal.token.transactionId,
                        editorReceipts,
                        nativeDispatcher,
                        schemes,
                    )
                }
            val indentRainbow =
                if (indentReceipts.isEmpty()) {
                    null
                } else {
                    StudioIndentRainbowOperation.reattach(
                        indentReceipts,
                        journal.token.transactionId,
                        observeProcess().getOrNull(),
                        nativeDispatcher,
                    )
                }
            val viewport =
                StudioCodeGlanceCapture.reattach(
                    viewportReceipts,
                    journal.token.transactionId,
                    nativeDispatcher,
                ) { observeProcess().getOrNull() }
            composeAccent(defaults, editor).withIndependentRollback(indentRainbow).withIndependentRollback(viewport)
        },
        publishAccepted = observeInput::restore,
        publishOnApply = false,
    )
}

private suspend fun captureAccentEditor(
    plan: AcceptancePlan.Commit,
    observation: StudioAccentObservation,
    nativeDispatcher: CoroutineContext,
    editor: StudioEditorSchemes,
): List<StudioEditorSchemeOperation> {
    val input = observation.palette
    val effects = observation.effects
    val manualApply = plan.trigger == AcceptanceTrigger.USER_APPLY && plan.route.themeChoice == null
    return StudioEditorSchemeOperation.captureRegistered(
        StudioEditorSchemeDomain.ACCENT,
        plan.document.header.transactionId,
        nativeDispatcher,
        editor,
        RegisteredSchemePreparation(
            registered = { scheme ->
                prepareEditorAccentElements(scheme, effects, accent = null, active = false, manualApply = manualApply)
            },
            active = { scheme ->
                val palette =
                    if (input == null) {
                        EditorSchemeOverrides.Recovery.prepareRestore(scheme, EditorSchemeOwner.AlwaysOn)
                    } else {
                        prepareAccentEditorPalette(scheme, input)
                    }
                palette +
                    prepareEditorAccentElements(
                        scheme,
                        effects,
                        input?.accent,
                        active = true,
                        manualApply = manualApply,
                    )
            },
        ),
    )
}

internal fun prepareAccentEditorPalette(
    scheme: EditorColorsScheme,
    input: AccentUiInput,
): List<EditorSchemeOverrides.PreparedOverride> =
    buildList {
        val owner = EditorSchemeOwner.AlwaysOn
        for (key in AccentEditorPalette.colorKeys) {
            val color =
                if (key == AccentEditorPalette.tabUnderline && input.tabMode == GlowTabMode.OFF) {
                    input.neutral ?: input.accent
                } else {
                    input.accent
                }
            add(EditorSchemeOverrides.prepareColorOverride(scheme, owner, key, color))
        }
        for (attribute in AccentEditorPalette.attributes(input.accent, scheme::getAttributes)) {
            add(EditorSchemeOverrides.prepareAttributeOverride(scheme, owner, attribute.first, attribute.second))
        }
    }

private fun composeAccent(
    defaults: StudioOwnerOperation?,
    editor: StudioOwnerOperation?,
): StudioOwnerOperation? =
    when {
        defaults == null -> editor
        editor == null -> defaults
        else -> StudioOwnerOperations(listOf(defaults, editor))
    }

private fun StudioOwnerOperation?.withIndependentRollback(other: StudioOwnerOperation?): StudioOwnerOperation? =
    when {
        this == null -> other
        other == null -> this
        else -> StudioOwnerOperations(listOf(this, other), restoreIndependently = true)
    }
