package dev.ayuislands.studio.session

import dev.ayuislands.studio.persistence.PortableReceipt
import dev.ayuislands.studio.persistence.RestoreStatus
import dev.ayuislands.theme.EditorSchemeChange
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/** Refreshes existing editors after the native Font values have settled. */
internal fun StudioOwnerOperation.refreshFontSchemeOnSettlement(nativeContext: CoroutineContext): StudioOwnerOperation =
    object : StudioOwnerOperation by this {
        private var restoreNeedsRefresh = false

        override suspend fun accept() {
            this@refreshFontSchemeOnSettlement.accept()
            if (fontPreferenceReceipts().any { it.status == RestoreStatus.OWNED }) {
                withContext(nativeContext) { EditorSchemeChange.publish() }
            }
        }

        override suspend fun restore(blocked: List<PortableReceipt>): RestoreContinuation {
            val before = fontPreferenceReceipts().associate { it.id to it.status }
            val continuation =
                try {
                    this@refreshFontSchemeOnSettlement.restore(blocked)
                } finally {
                    val restored =
                        fontPreferenceReceipts().any { receipt ->
                            receipt.status == RestoreStatus.RESTORED && before[receipt.id] != RestoreStatus.RESTORED
                        }
                    restoreNeedsRefresh = restoreNeedsRefresh || restored
                }
            if (continuation != RestoreContinuation.REQUIRED && restoreNeedsRefresh) {
                withContext(nativeContext) { EditorSchemeChange.publish() }
                restoreNeedsRefresh = false
            }
            return continuation
        }

        private fun fontPreferenceReceipts(): List<PortableReceipt> =
            receipts.filter { it.identity.field != StudioFontSchemeEnrollment.RECEIPT_FIELD }
    }
