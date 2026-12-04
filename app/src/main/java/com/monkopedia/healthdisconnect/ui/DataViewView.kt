package com.monkopedia.healthdisconnect.ui

import android.util.Log
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.records.Record
import com.monkopedia.healthdisconnect.DataViewAdapterViewModel
import com.monkopedia.healthdisconnect.DefaultHealthRecordMeasurementExtractor
import com.monkopedia.healthdisconnect.EntriesExportMode
import com.monkopedia.healthdisconnect.HealthDataModel
import com.monkopedia.healthdisconnect.GraphSharePreferences
import com.monkopedia.healthdisconnect.GraphShareTheme
import com.monkopedia.healthdisconnect.HealthDataWidgetContract
import com.monkopedia.healthdisconnect.HealthDataWidgetProvider
import com.monkopedia.healthdisconnect.PermissionsViewModel
import com.monkopedia.healthdisconnect.R
import com.monkopedia.healthdisconnect.WidgetPinSuccessReceiver
import com.monkopedia.healthdisconnect.buildAggregatedEntriesCsv
import com.monkopedia.healthdisconnect.buildRawEntriesCsv
import com.monkopedia.healthdisconnect.includeRawSamplesFlow
import com.monkopedia.healthdisconnect.chartSeriesColors
import com.monkopedia.healthdisconnect.graphShareDataStore
import com.monkopedia.healthdisconnect.incrementGraphShareDialogCount
import com.monkopedia.healthdisconnect.logWidgetFlow
import com.monkopedia.healthdisconnect.shareEntriesCsv
import com.monkopedia.healthdisconnect.shareGraphImage
import com.monkopedia.healthdisconnect.toGraphSharePreferences
import com.monkopedia.healthdisconnect.updateGraphSharePreferences
import com.monkopedia.healthdisconnect.enqueuePendingWidgetRequest
import com.monkopedia.healthdisconnect.consumeMatchingPendingWidgetRequest
import com.monkopedia.healthdisconnect.widgetBindingsFlow
import com.monkopedia.healthdisconnect.writeGraphSharePng
import com.monkopedia.healthdisconnect.writeEntriesCsvToCache
import org.koin.androidx.compose.koinViewModel
import com.monkopedia.healthdisconnect.model.BucketSize
import com.monkopedia.healthdisconnect.model.ChartRange
import com.monkopedia.healthdisconnect.model.ChartSettings
import com.monkopedia.healthdisconnect.model.ViewType
import com.monkopedia.healthdisconnect.model.MetricChartSettings
import com.monkopedia.healthdisconnect.model.RecordSelection
import com.monkopedia.healthdisconnect.model.TimeWindow
import com.monkopedia.healthdisconnect.model.availableTimeWindows
import com.monkopedia.healthdisconnect.model.isConfigValid
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.abs
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.material3.pulltorefresh.PullToRefreshBox

internal const val ENTRY_DETAILS_LOG_TAG = "HealthDisconnectEntry"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DataViewView(
    viewModel: DataViewAdapterViewModel,
    page: Int,
    healthDataModel: HealthDataModel = koinViewModel(),
    permissionsViewModel: PermissionsViewModel = koinViewModel(),
    headerPageOffset: Float = 0f,
    showHeader: Boolean = true,
    onOpenEntriesRequested: (Int) -> Unit = {},
    onOpenRangeRequested: (viewId: Int, range: ChartRange) -> Unit = { _, _ -> },
    onOpenEntriesInRangeRequested: (viewId: Int, range: ChartRange) -> Unit = { _, _ -> }
) {
    val context = LocalContext.current
    // Error strings resolved at composition rather than via context.getString in the action
    // callbacks below, per Compose's LocalContextGetResourceValueCall lint check.
    val graphShareFailedMessage = stringResource(R.string.graph_share_failed_message)
    val entriesExportFailedMessage = stringResource(R.string.data_view_export_failed)
    val widgetPinNotSupportedMessage = stringResource(R.string.widget_pin_not_supported)
    val widgetPinRequestFailedMessage = stringResource(R.string.widget_pin_request_failed)
    val clock = LocalClock.current
    val infoFlow = remember(viewModel, page) {
        viewModel.dataViews.map { list ->
            val viewId = list?.ordering?.getOrNull(page) ?: return@map null
            list.dataViews[viewId]
        }
    }
    val info by infoFlow.collectAsState(initial = null)
    if (info == null) return
    val view by viewModel.dataView(info!!.id).collectAsState(initial = null)
    if (view == null) return
    val graphSharePreferencesFlow = remember(context) {
        context.graphShareDataStore.data.map { prefs -> prefs.toGraphSharePreferences() }
    }
    val graphSharePreferences by graphSharePreferencesFlow.collectAsState(
        initial = GraphSharePreferences()
    )
    val widgetBindings by context.widgetBindingsFlow().collectAsState(initial = emptyMap())
    val grantedPermissions by permissionsViewModel.grantedPermissions.collectAsState(initial = emptySet())
    val hasHistoryPermission = grantedPermissions.contains(PermissionsViewModel.HISTORY_PERMISSION)
    var refreshTick by rememberSaveable(view!!.id) { mutableStateOf(0) }
    var isRefreshing by rememberSaveable(view!!.id) { mutableStateOf(false) }
    var lastRefreshedMillis by rememberSaveable(view!!.id) { mutableStateOf<Long?>(null) }
    var chartSettings by remember(view!!.id, view!!.chartSettings) {
        mutableStateOf(view!!.chartSettings)
    }
    var pendingTimeWindowRestore by rememberSaveable(view!!.id) { mutableStateOf<TimeWindow?>(null) }
    var autoClampedTimeWindow by rememberSaveable(view!!.id) { mutableStateOf<TimeWindow?>(null) }
    var selectedSelections by remember(view!!.id, view!!.records, view!!.chartSettings) {
        mutableStateOf(
            view!!.records.map { selection ->
                selection.withDefaultSettings(view!!.chartSettings)
            }
        )
    }
    // The finest bucket in use drives the adaptive window list: it's the tightest point-count
    // constraint, so its windows() are the ones that keep every metric legible/fast. The list is
    // then intersected with what history permission allows.
    val effectiveBucket = selectedSelections
        .mapNotNull { it.metricSettings?.bucketSize }
        .minByOrNull { it.ordinal }
        ?: chartSettings.bucketSize
    val bucketWindows = effectiveBucket.windows()
    val timeWindowOptions = availableTimeWindows(effectiveBucket, hasHistoryPermission)
    // When a bucket change makes the current window invalid for that bucket, snap to the nearest
    // valid one. This keys off the bucket's own windows (not the history-filtered list) so it stays
    // orthogonal to the history-permission clamp/restore below, which owns that concern.
    LaunchedEffect(effectiveBucket) {
        if (chartSettings.timeWindow !in bucketWindows) {
            chartSettings = chartSettings.copy(
                timeWindow = effectiveBucket.nearestWindow(chartSettings.timeWindow)
            )
        }
    }
    val recordCountFlow = remember(
        view!!.id,
        view!!.chartSettings,
        view!!.records,
        refreshTick
    ) { healthDataModel.collectRecordCount(view!!) }
    val metricSeriesFlow = remember(
        view!!.id,
        view!!.chartSettings,
        view!!.records,
        refreshTick
    ) { healthDataModel.collectAggregatedSeries(view!!) }
    val recordCount by recordCountFlow.collectAsState(initial = null)
    val metricSeriesList by metricSeriesFlow.collectAsState(initial = null)
    // The tapped chart bucket. Plain (not saveable) state, cleared whenever the plotted data or
    // its layout changes and dropped when the screen leaves composition.
    var chartSelection by remember(view!!.id, view!!.chartSettings, metricSeriesList) { mutableStateOf<Int?>(null) }
    val chartLoadIssuesFlow = remember(view!!.id) { healthDataModel.collectChartLoadIssues(view!!.id) }
    val chartLoadIssues by chartLoadIssuesFlow.collectAsState(initial = HealthDataModel.ChartLoadIssues())
    val isShowingChart = rememberSaveable(view!!.id) { mutableStateOf(true) }
    val isEditing =
        rememberSaveable(view!!.id) { mutableStateOf(!info.isConfigValid || !view.isConfigValid) }
    var selectedEntryForDetails by remember(view!!.id) { mutableStateOf<Record?>(null) }
    val entryDetailsMeasurementExtractor = remember { DefaultHealthRecordMeasurementExtractor() }
    var showAddMetricDialog by rememberSaveable(view!!.id) { mutableStateOf(false) }
    var showDeleteViewConfirmation by rememberSaveable(view!!.id) { mutableStateOf(false) }
    var replaceMetricTargetKey by rememberSaveable(view!!.id) { mutableStateOf<String?>(null) }
    var pendingMetricChoice by remember(view!!.id) { mutableStateOf<PendingMetricChoice?>(null) }
    var showGraphThemeDialog by rememberSaveable(view!!.id) { mutableStateOf(false) }
    var showGraphWarningDialog by rememberSaveable(view!!.id) { mutableStateOf(false) }
    var selectedGraphShareTheme by rememberSaveable(view!!.id) {
        mutableStateOf(graphSharePreferences.selectedTheme)
    }
    var graphShareDoNotShowAgainChecked by rememberSaveable(view!!.id) { mutableStateOf(false) }
    var isGraphShareInProgress by rememberSaveable(view!!.id) { mutableStateOf(false) }
    var graphShareError by rememberSaveable(view!!.id) { mutableStateOf<String?>(null) }
    var showShareOptionsSheet by rememberSaveable(view!!.id) { mutableStateOf(false) }
    var showEntriesExportModeDialog by rememberSaveable(view!!.id) { mutableStateOf(false) }
    var pendingEntriesWarningMode by rememberSaveable(view!!.id) {
        mutableStateOf<EntriesExportMode?>(null)
    }
    var isEntriesExporting by rememberSaveable(view!!.id) { mutableStateOf(false) }
    var entriesExportError by rememberSaveable(view!!.id) { mutableStateOf<String?>(null) }
    var entriesExportIssues by remember(view!!.id) { mutableStateOf<HealthDataModel.ChartLoadIssues?>(null) }
    var addWidgetError by rememberSaveable(view!!.id) { mutableStateOf<String?>(null) }
    val actionScope = rememberCoroutineScope()
    val refreshLabelFormatter = remember { DateTimeFormatter.ofPattern("h:mm:ss a") }
    var headerWidthPx by remember(view!!.id) { mutableStateOf(0f) }
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val screenWidthPx = with(density) { configuration.screenWidthDp.dp.toPx() }
    val fallbackHeaderWidthPx = with(density) { 160.dp.toPx() }
    val headerTravel = ((if (headerWidthPx > 0f) headerWidthPx else fallbackHeaderWidthPx) * 0.9f) + (screenWidthPx * 0.35f)
    val headerOffsetAbs = abs(headerPageOffset).coerceIn(0f, 1f)
    val hasWidgetForCurrentView = widgetBindings.values.any { it == view!!.id }
    fun chooseMetric(fqn: String, metricKey: String?, label: String, commit: () -> Unit) {
        val cls = PermissionsViewModel.classForFqn(fqn)
        if (cls == null) {
            commit()
            return
        }
        actionScope.launch {
            if (healthDataModel.hasRecentMetricData(cls, metricKey)) {
                commit()
            } else {
                pendingMetricChoice = PendingMetricChoice(label, commit)
            }
        }
    }

    fun resetEditStateToSaved() {
        chartSettings = view!!.chartSettings
        selectedSelections = view!!.records.map { selection ->
            selection.withDefaultSettings(view!!.chartSettings)
        }
    }
    fun metricDefaults(): MetricChartSettings = chartSettings.toMetricChartSettings()
    fun copiedMetricSettingsForNewSelection(): MetricChartSettings {
        return selectedSelections.firstOrNull()?.metricSettings ?: metricDefaults()
    }
    fun normalizedSelections(
        selections: List<RecordSelection>,
        settings: ChartSettings
    ): List<RecordSelection> {
        return selections
            .distinctBy { it.selectionKey() }
            .map { it.withDefaultSettings(settings) }
    }
    val hasUnsavedChanges = remember(
        view!!.chartSettings,
        view!!.records,
        chartSettings,
        selectedSelections
    ) {
        val savedSelections = normalizedSelections(view!!.records, view!!.chartSettings)
        val draftSelections = normalizedSelections(selectedSelections, chartSettings)
        view!!.chartSettings != chartSettings || savedSelections != draftSelections
    }
    fun saveChanges() {
        val newView = view!!.copy(
            records = normalizedSelections(selectedSelections, chartSettings),
            chartSettings = chartSettings
        )
        actionScope.launch {
            viewModel.updateView(newView)
        }
        isEditing.value = false
    }
    val hasGraphShareData = metricSeriesList?.any { it.points.isNotEmpty() } == true
    val currentColorScheme = MaterialTheme.colorScheme
    val activeGraphTheme = if (currentColorScheme.surface.luminance() < 0.5f) {
        GraphShareTheme.DARK
    } else {
        GraphShareTheme.LIGHT
    }
    val showGraphShareDoNotShowAgain = graphSharePreferences.dialogShownCount >= 2
    val shouldSkipGraphShareWarning =
        graphSharePreferences.hideDialog && graphSharePreferences.dialogShownCount >= 3
    fun launchGraphShare(
        selectedTheme: GraphShareTheme,
        hideDialogAfterShare: Boolean
    ) {
        val currentSeries = metricSeriesList ?: return
        if (currentSeries.isEmpty()) return
        actionScope.launch {
            isGraphShareInProgress = true
            try {
                context.updateGraphSharePreferences(
                    selectedTheme = selectedTheme,
                    hideDialog = hideDialogAfterShare
                )
                val imageFile = withContext(Dispatchers.IO) {
                    val seriesColorsOverride = if (selectedTheme == activeGraphTheme) {
                        chartSeriesColors(
                            theme = selectedTheme,
                            primaryColor = currentColorScheme.primary.toArgb(),
                            secondaryColor = currentColorScheme.secondary.toArgb()
                        )
                    } else {
                        null
                    }
                    writeGraphSharePng(
                        context = context,
                        title = info!!.name,
                        seriesList = currentSeries,
                        settings = view!!.chartSettings,
                        theme = selectedTheme,
                        seriesColorsOverride = seriesColorsOverride
                    )
                }
                shareGraphImage(
                    context = context,
                    imageFile = imageFile,
                    title = info!!.name
                )
            } catch (exception: Exception) {
                Log.e(ENTRY_DETAILS_LOG_TAG, "Failed to share graph image", exception)
                graphShareError = graphShareFailedMessage
            } finally {
                isGraphShareInProgress = false
            }
        }
    }
    fun launchEntriesExport(mode: EntriesExportMode) {
        actionScope.launch {
            isEntriesExporting = true
            try {
                val currentView = view!!
                val csvText = when (mode) {
                    EntriesExportMode.AGGREGATED -> {
                        val exported = healthDataModel.loadAggregatedSeriesForExport(currentView)
                        entriesExportIssues = exported.issues.takeUnless { it.isComplete }
                        buildAggregatedEntriesCsv(currentView, exported.series, exported.issues)
                    }

                    EntriesExportMode.RAW -> {
                        val exported = healthDataModel.loadRawDataForExport(currentView)
                        entriesExportIssues = exported.issues.takeUnless { it.isComplete }
                        buildRawEntriesCsv(
                            exported.records,
                            context.includeRawSamplesFlow().first(),
                            exported.issues
                        )
                    }
                }
                val file = withContext(Dispatchers.IO) {
                    writeEntriesCsvToCache(
                        context = context,
                        viewName = info?.name ?: "entries",
                        mode = mode,
                        csvText = csvText
                    )
                }
                shareEntriesCsv(
                    context = context,
                    viewName = info?.name ?: "entries",
                    file = file
                )
            } catch (exception: Exception) {
                Log.e(ENTRY_DETAILS_LOG_TAG, "Failed to export entries from graph view", exception)
                entriesExportError = entriesExportFailedMessage
            } finally {
                isEntriesExporting = false
            }
        }
    }
    fun requestWidgetPin() {
        val appWidgetManager = android.appwidget.AppWidgetManager.getInstance(context)
        if (!appWidgetManager.isRequestPinAppWidgetSupported) {
            logWidgetFlow("DataViewView.requestWidgetPin unsupportedLauncher viewId=${view!!.id}")
            addWidgetError = widgetPinNotSupportedMessage
            return
        }
        val widgetUpdateWindow = view!!.chartSettings.widgetUpdateWindow
        logWidgetFlow(
            "DataViewView.requestWidgetPin start viewId=${view!!.id} updateWindow=${widgetUpdateWindow.name}"
        )
        val provider = android.content.ComponentName(context, HealthDataWidgetProvider::class.java)
        val extras = android.os.Bundle().apply {
            putInt(HealthDataWidgetContract.EXTRA_PRESELECT_VIEW_ID, view!!.id)
            putBoolean(HealthDataWidgetContract.EXTRA_WIDGET_AUTO_CONFIG, true)
            putString(HealthDataWidgetContract.EXTRA_WIDGET_UPDATE_WINDOW, widgetUpdateWindow.name)
        }
        val callbackIntent = android.content.Intent(context, WidgetPinSuccessReceiver::class.java).apply {
            action = HealthDataWidgetContract.ACTION_WIDGET_PIN_SUCCESS
            putExtra(HealthDataWidgetContract.EXTRA_PRESELECT_VIEW_ID, view!!.id)
            putExtra(HealthDataWidgetContract.EXTRA_WIDGET_UPDATE_WINDOW, widgetUpdateWindow.name)
        }
        val successCallback = android.app.PendingIntent.getBroadcast(
            context,
            view!!.id,
            callbackIntent,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_MUTABLE
        )
        actionScope.launch {
            context.enqueuePendingWidgetRequest(
                viewId = view!!.id,
                updateWindowName = widgetUpdateWindow.name
            )
            logWidgetFlow(
                "DataViewView.requestWidgetPin queuedPending viewId=${view!!.id} updateWindow=${widgetUpdateWindow.name}"
            )
            val accepted = appWidgetManager.requestPinAppWidget(
                provider,
                extras,
                successCallback
            )
            logWidgetFlow(
                "DataViewView.requestWidgetPin launcherAccepted=$accepted viewId=${view!!.id}"
            )
            if (!accepted) {
                context.consumeMatchingPendingWidgetRequest(
                    viewId = view!!.id,
                    updateWindowName = widgetUpdateWindow.name
                )
                logWidgetFlow(
                    "DataViewView.requestWidgetPin rejectedByLauncher viewId=${view!!.id}"
                )
                addWidgetError = widgetPinRequestFailedMessage
            }
        }
    }

    LaunchedEffect(graphSharePreferences.selectedTheme, showGraphThemeDialog, showGraphWarningDialog) {
        if (!showGraphThemeDialog && !showGraphWarningDialog) {
            selectedGraphShareTheme = graphSharePreferences.selectedTheme
        }
    }

    LaunchedEffect(recordCount, metricSeriesList) {
        if ((recordCount != null || metricSeriesList != null) && lastRefreshedMillis == null) {
            lastRefreshedMillis = clock.millis()
        }
    }
    LaunchedEffect(
        hasHistoryPermission,
        chartSettings.timeWindow,
        view!!.chartSettings.timeWindow,
        view!!.id
    ) {
        if (!hasHistoryPermission) {
            if (chartSettings.timeWindow !in timeWindowOptions) {
                if (pendingTimeWindowRestore == null) {
                    pendingTimeWindowRestore = chartSettings.timeWindow
                }
                autoClampedTimeWindow = TimeWindow.DAYS_30
                chartSettings = chartSettings.copy(timeWindow = TimeWindow.DAYS_30)
            } else if (
                autoClampedTimeWindow != null &&
                chartSettings.timeWindow != autoClampedTimeWindow
            ) {
                pendingTimeWindowRestore = null
                autoClampedTimeWindow = null
            }
            return@LaunchedEffect
        }

        val restoreWindow = pendingTimeWindowRestore
        if (
            restoreWindow != null &&
            autoClampedTimeWindow != null &&
            chartSettings.timeWindow == autoClampedTimeWindow &&
            view!!.chartSettings.timeWindow == restoreWindow &&
            restoreWindow in timeWindowOptions
        ) {
            chartSettings = chartSettings.copy(timeWindow = restoreWindow)
        }
        pendingTimeWindowRestore = null
        autoClampedTimeWindow = null
    }

    val refreshScope = rememberCoroutineScope()
    Box(Modifier.fillMaxSize()) {
        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = {
                refreshScope.launch {
                    isRefreshing = true
                    try {
                        healthDataModel.refreshMetricsWithData()
                        refreshTick += 1
                    } finally {
                        lastRefreshedMillis = clock.millis()
                        isRefreshing = false
                    }
                }
            }
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    start = 11.dp,
                    end = 11.dp,
                    top = 17.dp,
                    bottom = if (hasUnsavedChanges) 96.dp else 13.dp
                )
            ) {
                item {
                    Text(
                        text = info!!.name,
                        style = if (configuration.screenWidthDp < 600) {
                            MaterialTheme.typography.headlineSmall
                        } else {
                            MaterialTheme.typography.headlineMedium
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .onSizeChanged { headerWidthPx = it.width.toFloat() }
                            .graphicsLayer {
                                translationX = headerPageOffset * headerTravel
                                alpha = if (showHeader) (1f - (0.35f * headerOffsetAbs)) else 0f
                                val headerScale = 1f - (0.08f * headerOffsetAbs)
                                scaleX = headerScale
                                scaleY = headerScale
                            },
                        textAlign = TextAlign.Center
                    )
                    val refreshedAtText = lastRefreshedMillis?.let { refreshedAt ->
                        Instant.ofEpochMilli(refreshedAt)
                            .atZone(ZoneId.systemDefault())
                            .toLocalTime()
                            .format(refreshLabelFormatter)
                    }
                    if (refreshedAtText != null) {
                        Text(
                            text = stringResource(R.string.data_view_last_refreshed, refreshedAtText),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .offset(y = (-2).dp),
                            textAlign = TextAlign.Center
                        )
                    }
                    Spacer(Modifier.height(11.dp))
                }

                if (view!!.type == ViewType.CHART) {
                    item {
                        // Intraday views report the window's own span (a 1-hour window reads
                        // "1 hour", not the count of distinct clock-hours the buckets straddle).
                        // Coarser views count their distinct buckets and label by the bucket's own
                        // granularity — points are already snapped to bucket starts upstream, so a
                        // WEEK view reads "N weeks" and a MONTH view "N months", not "N days".
                        val intradaySpanHours = chartSettings.timeWindow.intradaySpanHours
                        val graphSpanLabel = if (intradaySpanHours != null) {
                            pluralStringResource(
                                R.plurals.data_view_graph_hours,
                                intradaySpanHours,
                                intradaySpanHours
                            )
                        } else {
                            val buckets = metricSeriesList
                                ?.flatMap { it.points }
                                ?.map { it.instant }
                                ?.distinct()?.size ?: 0
                            val bucketPlural = when (effectiveBucket) {
                                BucketSize.WEEK -> R.plurals.data_view_graph_weeks
                                BucketSize.MONTH -> R.plurals.data_view_graph_months
                                BucketSize.MINUTE, BucketSize.HOUR ->
                                    R.plurals.data_view_graph_hours
                                BucketSize.DAY -> R.plurals.data_view_graph_days
                            }
                            pluralStringResource(bucketPlural, buckets, buckets)
                        }
                        ToggleSection(
                            labelText = graphSpanLabel,
                            visibleState = isShowingChart,
                            collapsible = false,
                            showArrow = false
                        ) {
                            if (metricSeriesList == null) {
                                GraphStatePlaceholder(
                                    isLoading = true,
                                    message = stringResource(R.string.loading_message),
                                    reserveLegendRows = view!!.records.size.coerceIn(1, HealthDataModel.MAX_CHART_SERIES)
                                )
                            } else if (metricSeriesList!!.isEmpty()) {
                                val hasAnyEntries = (recordCount?.count ?: 0) > 0
                                GraphStatePlaceholder(
                                    isLoading = false,
                                    message = stringResource(
                                        chartLoadIssues.readFailure?.messageRes()
                                            ?: if (hasAnyEntries) {
                                                R.string.data_view_no_graphable_with_hint
                                            } else {
                                                R.string.data_view_no_graphable
                                            }
                                    ),
                                    reserveLegendRows = view!!.records.size.coerceIn(1, HealthDataModel.MAX_CHART_SERIES)
                                )
                            } else {
                                ChartLoadIssueNotices(chartLoadIssues)
                                if (view!!.records.size > HealthDataModel.MAX_CHART_SERIES) {
                                    Text(
                                        stringResource(
                                            R.string.data_view_showing_first_metrics,
                                            HealthDataModel.MAX_CHART_SERIES
                                        ),
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                                MetricOverTimeChart(
                                    seriesList = metricSeriesList!!,
                                    settings = view!!.chartSettings,
                                    selectedSlot = chartSelection,
                                    onSelectedSlotChange = { chartSelection = it },
                                    onOpenEntries = { onOpenEntriesInRangeRequested(view!!.id, it) },
                                    onOpenRange = { onOpenRangeRequested(view!!.id, it) },
                                    onShareClick = if (hasGraphShareData) {
                                        {
                                            if (isGraphShareInProgress) return@MetricOverTimeChart
                                            showShareOptionsSheet = true
                                        }
                                    } else {
                                        null
                                    }
                                )
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                }

                entriesSection(
                    scope = this,
                    recordCount = recordCount,
                    onOpenEntries = { onOpenEntriesRequested(view!!.id) }
                )

                viewConfigurationSection(
                    scope = this,
                    healthDataModel = healthDataModel,
                    isEditing = isEditing,
                    chartSettings = chartSettings,
                    onChartSettingsChanged = { chartSettings = it },
                    timeWindowOptions = timeWindowOptions,
                    selectedSelections = selectedSelections,
                    onSelectedSelectionsChanged = { selectedSelections = it },
                    onResetEditStateToSaved = { resetEditStateToSaved() },
                    onShowAddMetricDialog = { showAddMetricDialog = true },
                    onShowDeleteViewConfirmation = { showDeleteViewConfirmation = true },
                    onReplaceMetric = { replaceMetricTargetKey = it.selectionKey() },
                    showWidgetUpdateWindowControl = hasWidgetForCurrentView
                )
            }
        }
        AnimatedVisibility(
            visible = hasUnsavedChanges,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 11.dp, vertical = 11.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilledTonalButton(
                    modifier = Modifier
                        .weight(1f)
                        .testTag("data_view_discard_button"),
                    onClick = {
                        resetEditStateToSaved()
                        isEditing.value = false
                    }
                ) {
                    Text(stringResource(R.string.data_view_discard))
                }
                Button(
                    modifier = Modifier
                        .weight(1f)
                        .testTag("data_view_save_button"),
                    onClick = { saveChanges() }
                ) {
                    Text(stringResource(R.string.data_view_save))
                }
            }
        }
    }

    if (showAddMetricDialog) {
        // Remembered: an empty cached result re-probes on every collect (38 reads), so collect once
        // per dialog opening, not on every recomposition.
        val available = remember { healthDataModel.collectMetricsWithData() }.collectAsState(initial = null).value
        val typesWithData = (available ?: PermissionsViewModel.CLASSES).toList()
        val existingSelectionKeys = selectedSelections.map { it.selectionKey() }.toSet()
        AlertDialog(
            onDismissRequest = { showAddMetricDialog = false },
            title = { Text(stringResource(R.string.data_view_select_metric_to_add)) },
            text = {
                TwoLevelMetricPicker(
                    typesWithData = typesWithData,
                    optionsFor = { cls ->
                        healthDataModel.recordSelectionOptions(
                            recordClass = cls,
                            metricSettings = copiedMetricSettingsForNewSelection()
                        )
                    },
                    isSelectable = { option ->
                        option.selection.selectionKey() !in existingSelectionKeys
                    },
                    onPick = { option ->
                        showAddMetricDialog = false
                        chooseMetric(
                            fqn = option.selection.fqn,
                            metricKey = option.selection.metricKey,
                            label = option.label
                        ) {
                            selectedSelections = (selectedSelections + option.selection)
                                .distinctBy { it.selectionKey() }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp),
                    emptyContent = {
                        Text(
                            text = stringResource(R.string.data_view_no_more_metrics_to_add),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                )
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showAddMetricDialog = false }) {
                    Text(stringResource(R.string.data_view_close))
                }
            }
        )
    }

    val metricToReplace = replaceMetricTargetKey
    if (metricToReplace != null) {
        // Remembered: an empty cached result re-probes on every collect (38 reads), so collect once
        // per dialog opening, not on every recomposition.
        val available = remember { healthDataModel.collectMetricsWithData() }.collectAsState(initial = null).value
        val typesWithData = (available ?: PermissionsViewModel.CLASSES).toList()
        val targetSelection = selectedSelections.firstOrNull { it.selectionKey() == metricToReplace }
        AlertDialog(
            onDismissRequest = { replaceMetricTargetKey = null },
            title = { Text(stringResource(R.string.data_view_select_replacement_metric)) },
            text = {
                TwoLevelMetricPicker(
                    typesWithData = typesWithData,
                    optionsFor = { cls ->
                        healthDataModel.recordSelectionOptions(
                            recordClass = cls,
                            metricSettings = targetSelection?.metricSettings
                                ?: copiedMetricSettingsForNewSelection()
                        )
                    },
                    isSelectable = { option ->
                        val optionKey = option.selection.selectionKey()
                        optionKey == metricToReplace ||
                            selectedSelections.none { it.selectionKey() == optionKey }
                    },
                    onPick = { option ->
                        replaceMetricTargetKey = null
                        chooseMetric(
                            fqn = option.selection.fqn,
                            metricKey = option.selection.metricKey,
                            label = option.label
                        ) {
                            selectedSelections = selectedSelections.map { selection ->
                                if (selection.selectionKey() == metricToReplace) {
                                    selection.copy(
                                        fqn = option.selection.fqn,
                                        metricKey = option.selection.metricKey
                                    )
                                } else {
                                    selection
                                }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp)
                )
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { replaceMetricTargetKey = null }) {
                    Text(stringResource(R.string.data_view_close))
                }
            }
        )
    }

    pendingMetricChoice?.let { pending ->
        MetricNoDataWarningDialog(
            pending = pending,
            onConfirm = {
                pending.commit()
                pendingMetricChoice = null
            },
            onDismiss = { pendingMetricChoice = null }
        )
    }

    if (showDeleteViewConfirmation) {
        AlertDialog(
            onDismissRequest = { showDeleteViewConfirmation = false },
            title = { Text(stringResource(R.string.data_view_delete_view_title)) },
            text = { Text(stringResource(R.string.data_view_delete_view_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        actionScope.launch { viewModel.deleteView(view!!.id) }
                        showDeleteViewConfirmation = false
                    }
                ) {
                    Text(stringResource(R.string.data_view_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteViewConfirmation = false }) {
                    Text(stringResource(R.string.data_view_cancel))
                }
            }
        )
    }

    if (showShareOptionsSheet) {
        GraphShareActionsBottomSheet(
            onDismiss = { showShareOptionsSheet = false },
            onShareGraph = {
                showShareOptionsSheet = false
                selectedGraphShareTheme = graphSharePreferences.selectedTheme
                graphShareDoNotShowAgainChecked = false
                showGraphThemeDialog = true
            },
            onShareEntries = {
                showShareOptionsSheet = false
                showEntriesExportModeDialog = true
            },
            onAddWidget = {
                showShareOptionsSheet = false
                requestWidgetPin()
            }
        )
    }

    if (showEntriesExportModeDialog) {
        EntriesExportModeDialog(
            testTagPrefix = "graph_entries_export",
            onDismiss = { showEntriesExportModeDialog = false },
            onExportModeSelected = { mode ->
                showEntriesExportModeDialog = false
                pendingEntriesWarningMode = mode
            }
        )
    }

    pendingEntriesWarningMode?.let { mode ->
        DataLeavingAppWarningDialog(
            title = stringResource(R.string.data_view_export_warning_title),
            message = stringResource(R.string.data_view_export_warning_message),
            confirmLabel = stringResource(R.string.data_view_export_continue),
            dismissLabel = stringResource(R.string.data_view_cancel),
            onDismiss = { pendingEntriesWarningMode = null },
            onConfirm = {
                pendingEntriesWarningMode = null
                launchEntriesExport(mode)
            }
        )
    }

    entriesExportIssues?.let { issues ->
        ExportIncompleteDialog(issues, onDismiss = { entriesExportIssues = null })
    }

    entriesExportError?.let { message ->
        AlertDialog(
            onDismissRequest = { entriesExportError = null },
            title = { Text(stringResource(R.string.data_view_export_error_title)) },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = { entriesExportError = null }) {
                    Text(stringResource(R.string.data_view_close))
                }
            }
        )
    }

    addWidgetError?.let { message ->
        AlertDialog(
            onDismissRequest = { addWidgetError = null },
            title = { Text(stringResource(R.string.widget_add_error_title)) },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = { addWidgetError = null }) {
                    Text(stringResource(R.string.data_view_close))
                }
            }
        )
    }

    if (showGraphThemeDialog) {
        GraphShareThemeDialog(
            title = info!!.name,
            seriesList = metricSeriesList.orEmpty(),
            settings = view!!.chartSettings,
            selectedTheme = selectedGraphShareTheme,
            onThemeSelected = { selectedGraphShareTheme = it },
            onDismiss = { showGraphThemeDialog = false },
            onContinue = {
                showGraphThemeDialog = false
                if (shouldSkipGraphShareWarning) {
                    launchGraphShare(
                        selectedTheme = selectedGraphShareTheme,
                        hideDialogAfterShare = true
                    )
                } else {
                    showGraphWarningDialog = true
                    graphShareDoNotShowAgainChecked = false
                    actionScope.launch {
                        context.incrementGraphShareDialogCount()
                    }
                }
            }
        )
    }

    if (showGraphWarningDialog) {
        DataLeavingAppWarningDialog(
            title = stringResource(R.string.graph_share_warning_title),
            message = stringResource(R.string.graph_share_warning_message),
            confirmLabel = stringResource(R.string.graph_share_confirm),
            dismissLabel = stringResource(R.string.graph_share_cancel),
            showDoNotShowAgainOption = showGraphShareDoNotShowAgain,
            doNotShowAgainLabel = stringResource(R.string.graph_share_do_not_show_again),
            doNotShowAgainChecked = graphShareDoNotShowAgainChecked,
            onDoNotShowAgainChanged = { checked ->
                graphShareDoNotShowAgainChecked = checked
            },
            onDismiss = { showGraphWarningDialog = false },
            onConfirm = {
                showGraphWarningDialog = false
                launchGraphShare(
                    selectedTheme = selectedGraphShareTheme,
                    hideDialogAfterShare = showGraphShareDoNotShowAgain &&
                        graphShareDoNotShowAgainChecked
                )
            }
        )
    }

    graphShareError?.let { message ->
        AlertDialog(
            onDismissRequest = { graphShareError = null },
            title = { Text(stringResource(R.string.graph_share_error_title)) },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = { graphShareError = null }) {
                    Text(stringResource(R.string.data_view_close))
                }
            }
        )
    }

    selectedEntryForDetails?.let { record ->
        val details = recordDetailsTextForView(
            view = view!!,
            record = record,
            measurementExtractor = entryDetailsMeasurementExtractor
        )
        LaunchedEffect(record) {
            if (Log.isLoggable(ENTRY_DETAILS_LOG_TAG, Log.DEBUG)) {
                Log.d(ENTRY_DETAILS_LOG_TAG, details)
            }
        }
        AlertDialog(
            onDismissRequest = { selectedEntryForDetails = null },
            title = { Text(stringResource(R.string.data_view_entry_details_title)) },
            text = {
                Text(
                    details,
                    style = MaterialTheme.typography.bodySmall
                )
            },
            confirmButton = {
                TextButton(onClick = { selectedEntryForDetails = null }) {
                    Text(stringResource(R.string.data_view_close))
                }
            }
        )
    }
}

internal fun HealthDataModel.ReadFailure.messageRes(): Int = when (this) {
    HealthDataModel.ReadFailure.RATE_LIMITED -> R.string.data_view_chart_rate_limited
    HealthDataModel.ReadFailure.OTHER -> R.string.data_view_chart_read_failed
}

/** Says why a drawn chart may show less than the data Health Connect holds (issue #112). */
@Composable
internal fun ChartLoadIssueNotices(issues: HealthDataModel.ChartLoadIssues) {
    issues.readFailure?.let { failure ->
        Text(
            stringResource(failure.messageRes()),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.error
        )
    }
    issues.truncatedSince?.let { since ->
        val date = since.atZone(ZoneId.systemDefault()).toLocalDate()
            .format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
        Text(
            stringResource(R.string.data_view_chart_truncated, date),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
