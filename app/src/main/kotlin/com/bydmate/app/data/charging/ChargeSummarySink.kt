package com.bydmate.app.data.charging

import com.bydmate.app.data.telegram.TelegramReporter
import javax.inject.Inject
import javax.inject.Singleton

/** Where the short summary of a DC charge goes. A seam: the finalizer is tested without a bot. */
interface ChargeSummarySink {
    suspend fun send(chargeId: Long, text: String)
}

/** The Telegram bot of the backup settings; does nothing when no bot is connected. */
@Singleton
class TelegramChargeSummarySink @Inject constructor(
    private val reporter: TelegramReporter,
) : ChargeSummarySink {
    override suspend fun send(chargeId: Long, text: String) {
        reporter.sendChargeSummary(chargeId, text)
    }
}
