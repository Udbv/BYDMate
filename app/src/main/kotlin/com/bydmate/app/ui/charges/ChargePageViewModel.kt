package com.bydmate.app.ui.charges

import android.content.Context
import android.os.Environment
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bydmate.app.R
import com.bydmate.app.data.local.dao.ChargeDetailsDao
import com.bydmate.app.data.local.dao.ChargeSampleDao
import com.bydmate.app.data.local.entity.ChargeDetailsEntity
import com.bydmate.app.data.local.entity.ChargeEntity
import com.bydmate.app.data.local.entity.ChargeSampleEntity
import com.bydmate.app.data.repository.ChargeRepository
import com.bydmate.app.data.repository.SettingsRepository
import com.bydmate.app.util.AppStrings
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

data class ChargePageUiState(
    val loading: Boolean = true,
    val charge: ChargeEntity? = null,
    val details: ChargeDetailsEntity? = null,
    val samples: List<ChargeSampleEntity> = emptyList(),
    val currencySymbol: String = "",
    val axis: ChartAxis = ChartAxis.TIME,
    val visible: Set<CurveSeries> = DEFAULT_VISIBLE,
    /** Index into [samples] the driver touched; null = none yet. */
    val selected: Int? = null,
    val exportStatus: String? = null,
) {
    /** No curve at all: the head unit slept through the charge. */
    val noCurve: Boolean get() = samples.isEmpty()

    /** A curve that holds under 90 % of the charge. */
    val partial: Boolean get() = samples.isNotEmpty() && (details?.coveragePct ?: 100) < PARTIAL_BELOW_PCT

    companion object {
        val DEFAULT_VISIBLE = setOf(CurveSeries.POWER, CurveSeries.CURRENT, CurveSeries.SOC)
        const val PARTIAL_BELOW_PCT = 90
    }
}

/** The page of one charge: its summary, its curve, and the CSV of the curve. */
@HiltViewModel
@Suppress("LongParameterList") // one source per thing the page shows
class ChargePageViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val chargeRepository: ChargeRepository,
    private val sampleDao: ChargeSampleDao,
    private val detailsDao: ChargeDetailsDao,
    private val settingsRepository: SettingsRepository,
    private val appStrings: AppStrings,
    @ApplicationContext private val context: Context,
) : ViewModel() {

    private val chargeId: Long = savedStateHandle.get<Long>(ARG_CHARGE_ID) ?: 0L

    private val _uiState = MutableStateFlow(ChargePageUiState())
    val uiState: StateFlow<ChargePageUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch { load() }
    }

    fun select(index: Int?) {
        _uiState.update { it.copy(selected = index?.takeIf { i -> i in it.samples.indices }) }
    }

    fun setAxis(axis: ChartAxis) = _uiState.update { it.copy(axis = axis, selected = null) }

    fun toggle(series: CurveSeries) = _uiState.update {
        val next = if (series in it.visible) it.visible - series else it.visible + series
        // The last curve stays: an empty chart says nothing.
        if (next.isEmpty()) it else it.copy(visible = next)
    }

    private suspend fun load() {
        val charge = chargeRepository.getChargeById(chargeId)
        if (charge == null) {
            _uiState.update { it.copy(loading = false) }
            return
        }
        val samples = sampleDao.getByCharge(chargeId)
        _uiState.update {
            it.copy(
                loading = false,
                charge = charge,
                details = detailsDao.getByCharge(chargeId),
                samples = samples,
                currencySymbol = settingsRepository.getCurrencySymbol(),
            )
        }
    }

    /** Writes the CSV of this charge into Download and says where it went. */
    fun exportCsv() {
        val state = _uiState.value
        val charge = state.charge ?: return
        viewModelScope.launch {
            val status = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = listOfNotNull(
                        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                        File("/storage/emulated/0/Download"),
                        context.getExternalFilesDir(null),
                    ).firstOrNull { (it.isDirectory || it.mkdirs()) && it.canWrite() }
                        ?: error("no writable folder")
                    val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date(charge.startTs))
                    val file = File(dir, "charge-$stamp-${charge.id}.csv")
                    file.writeText(ChargeCsv.build(charge, state.details, state.samples))
                    appStrings.get(R.string.charge_page_export_done, "${dir.name}/${file.name}")
                }.getOrElse { appStrings.get(R.string.charge_page_export_failed) }
            }
            _uiState.update { it.copy(exportStatus = status) }
        }
    }

    companion object {
        const val ARG_CHARGE_ID = "chargeId"
        const val ROUTE = "charge/{$ARG_CHARGE_ID}"
        fun route(id: Long) = "charge/$id"
    }
}
