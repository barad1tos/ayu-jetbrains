package dev.ayuislands.studio

import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.logger
import com.intellij.util.concurrency.AppExecutorUtil
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.licensing.resolveEntitlement
import dev.ayuislands.rotation.ClockSample
import dev.ayuislands.studio.fields.resolveEntitlement
import dev.ayuislands.studio.runtime.StudioRotationBindings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

@Service(Service.Level.APP)
internal class StudioService(
    scope: CoroutineScope,
) {
    val application by lazy { StudioApplicationLifetime(scope, StudioPlatformStorage(Dispatchers.IO)) }
}

/** Retains one native graph for the application service's lifetime. */
internal class StudioApplicationLifetime(
    private val scope: CoroutineScope,
    storage: StudioPlatformStorage,
    private val readLicense: () -> Boolean? = LicenseChecker::isLicensed,
) {
    val platform =
        createStudioPlatformApplication(
            storage = storage,
            observeEntitlement = ::observeEntitlement,
            rotationBindings =
                StudioRotationBindings(
                    scope = scope,
                    clock = { ClockSample(System.currentTimeMillis(), System.nanoTime()) },
                    scheduler = AppExecutorUtil.getAppScheduledExecutorService(),
                    reportFault = { LOG.warn("Ayu Islands could not advance accent rotation: $it") },
                ),
        )

    init {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                platform.close()
            }
        }
    }

    suspend fun open(retry: Boolean = false): StudioApplicationState {
        scope.ensureActive()
        return platform.open(scope, retry)
    }

    private fun observeEntitlement(): LicenseEntitlement {
        val rawLicense = readLicense()
        val now = System.currentTimeMillis()
        val retained = platform.studio.confirmedDocument()?.runtime
        return (retained?.resolveEntitlement(rawLicense, now) ?: resolveEntitlement(rawLicense, 0, now)).entitlement
    }

    private companion object {
        val LOG = logger<StudioApplicationLifetime>()
    }
}
