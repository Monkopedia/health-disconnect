@file:OptIn(ExperimentalCoroutinesApi::class)

package com.monkopedia.healthdisconnect

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.BasalBodyTemperatureRecord
import androidx.health.connect.client.records.BasalMetabolicRateRecord
import androidx.health.connect.client.records.BloodGlucoseRecord
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.BodyTemperatureRecord
import androidx.health.connect.client.records.BodyWaterMassRecord
import androidx.health.connect.client.records.BoneMassRecord
import androidx.health.connect.client.records.CervicalMucusRecord
import androidx.health.connect.client.records.CyclingPedalingCadenceRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ElevationGainedRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.FloorsClimbedRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.HeightRecord
import androidx.health.connect.client.records.HydrationRecord
import androidx.health.connect.client.records.IntermenstrualBleedingRecord
import androidx.health.connect.client.records.LeanBodyMassRecord
import androidx.health.connect.client.records.MenstruationFlowRecord
import androidx.health.connect.client.records.MenstruationPeriodRecord
import androidx.health.connect.client.records.NutritionRecord
import androidx.health.connect.client.records.OvulationTestRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.PowerRecord
import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SexualActivityRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.SpeedRecord
import androidx.health.connect.client.records.StepsCadenceRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.Vo2MaxRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.WheelchairPushesRecord
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlin.reflect.KClass
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class PermissionGrant {
    /** The grant check has not answered yet. */
    Unknown,

    /** Permissions are missing and the user has not chosen to ignore them. */
    Needed,

    /** Permissions are granted, or the user chose to continue without them. */
    Granted
}

class PermissionsViewModel(
    context: Application,
    val healthConnectClient: HealthConnectClient?
) : AndroidViewModel(context) {

    private val providerPackageName = "com.google.android.apps.healthdata"
    val availabilityStatus: Int
        get() = HealthConnectClient.getSdkStatus(getApplication(), providerPackageName)
    val requestPermissionActivityContract =
        PermissionController.createRequestPermissionResultContract()

    private val _updateUnavailable = MutableStateFlow(false)

    /** True once [launchUpdate] found nothing on the device able to open a Health Connect listing. */
    val updateUnavailable: StateFlow<Boolean> = _updateUnavailable

    /**
     * Opens Health Connect's store listing: the Play Store if present, otherwise the web listing.
     * Started from the Application context, so each intent needs [Intent.FLAG_ACTIVITY_NEW_TASK],
     * and F-Droid / de-Googled devices may have no Play Store (issue #116). If nothing can open
     * either, [updateUnavailable] is set so the screen can say so instead of crashing.
     */
    fun launchUpdate() {
        val context = getApplication<Application>()
        val playStore = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("market://details?id=$providerPackageName&url=healthconnect%3A%2F%2Fonboarding")
        ).apply {
            setPackage("com.android.vending")
            putExtra("overlay", true)
            putExtra("callerId", context.packageName)
        }
        val webListing = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://play.google.com/store/apps/details?id=$providerPackageName")
        )
        val launched = listOf(playStore, webListing).any { intent ->
            try {
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                true
            } catch (exception: ActivityNotFoundException) {
                Log.w(PERMISSIONS_TAG, "Cannot open ${intent.data?.scheme} listing (${exception.errorLabel()})")
                false
            }
        }
        _updateUnavailable.value = !launched
    }

    private var ignoredPermissions = MutableStateFlow(false)
    private var checkTrigger = MutableSharedFlow<Unit>()
    val grantedPermissions: Flow<Set<String>>
        get() = if (availabilityStatus == HealthConnectClient.SDK_AVAILABLE) {
            checkTrigger.onStart { emit(Unit) }.flatMapLatest {
                flow {
                    while (true) {
                        emit(healthConnectClient!!.permissionController.getGrantedPermissions())
                        delay(CHECK_RATE)
                    }
                }
            }
        } else {
            flowOf(emptySet())
        }
    /**
     * Whether the UI may proceed past the permission request. Starts at [PermissionGrant.Unknown]
     * until the grant check answers (issue #94); the check itself never produces Unknown.
     *
     * Held here as a single [StateFlow] rather than rebuilt per read, so a composition recreated by
     * a configuration change (rotation, theme, locale) sees the last answer at once instead of
     * flashing the checking state for another IPC round trip. The upstream stays subscribed for
     * [STOP_TIMEOUT] after the last collector leaves; once restarted, `onStart` in
     * [grantedPermissions] re-checks the grant, and while it runs [onResult] re-checks it directly.
     * The availability status is read on each upstream start, as it was on each read before.
     */
    val permissionGrant: StateFlow<PermissionGrant> = flow { emit(availabilityStatus) }
        .flatMapLatest { status ->
            if (status == HealthConnectClient.SDK_AVAILABLE) {
                combine(
                    grantedPermissions.map { granted -> granted.containsAll(PERMISSIONS) },
                    ignoredPermissions
                ) { grantedPermissions, ignoredPermissions ->
                    if (grantedPermissions || ignoredPermissions) PermissionGrant.Granted else PermissionGrant.Needed
                }
            } else {
                flowOf(PermissionGrant.Granted)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT), PermissionGrant.Unknown)

    fun ignorePermissions() {
        ignoredPermissions.value = true
    }

    /**
     * Re-checks the grant now, keeping the last answer until the check returns. Called each time
     * the screen resumes, since the user may have changed the grant in Health Connect's settings
     * while the upstream stayed subscribed (under [STOP_TIMEOUT] away), which would otherwise hold
     * the old answer until the next [CHECK_RATE] poll. Skipped while no answer exists yet, since
     * the upstream's first check is still running then.
     */
    fun recheck() {
        if (permissionGrant.value == PermissionGrant.Unknown) return
        viewModelScope.launch {
            checkTrigger.emit(Unit)
        }
    }

    fun onResult(granted: Set<String>) {
        viewModelScope.launch {
            checkTrigger.emit(Unit)
        }
        val appContext = getApplication<Application>()
        viewModelScope.launch {
            try {
                HealthDataWidgetScheduler.scheduleAll(appContext)
                HealthDataWidgetUpdater.updateAllWidgets(appContext)
                logWidgetFlow("PermissionsViewModel.onResult refreshedWidgets")
            } catch (exception: Exception) {
                logWidgetFlowError("PermissionsViewModel.onResult widgetRefreshFailed", exception)
            }
        }
    }

    companion object {
        private val CHECK_RATE = 30.seconds
        private const val STOP_TIMEOUT = 5_000L
        const val HISTORY_PERMISSION = HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY
        const val BACKGROUND_PERMISSION = HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND
        val CLASSES = setOf(
            ActiveCaloriesBurnedRecord::class,
            BasalBodyTemperatureRecord::class,
            BasalMetabolicRateRecord::class,
            BloodGlucoseRecord::class,
            BloodPressureRecord::class,
            BodyFatRecord::class,
            BodyTemperatureRecord::class,
            BodyWaterMassRecord::class,
            BoneMassRecord::class,
            CervicalMucusRecord::class,
            CyclingPedalingCadenceRecord::class,
            DistanceRecord::class,
            ElevationGainedRecord::class,
            ExerciseSessionRecord::class,
            FloorsClimbedRecord::class,
            HeartRateRecord::class,
            HeartRateVariabilityRmssdRecord::class,
            HeightRecord::class,
            HydrationRecord::class,
            IntermenstrualBleedingRecord::class,
            LeanBodyMassRecord::class,
            MenstruationFlowRecord::class,
            MenstruationPeriodRecord::class,
            NutritionRecord::class,
            OvulationTestRecord::class,
            OxygenSaturationRecord::class,
            PowerRecord::class,
            RespiratoryRateRecord::class,
            RestingHeartRateRecord::class,
            SexualActivityRecord::class,
            SleepSessionRecord::class,
            SpeedRecord::class,
            StepsCadenceRecord::class,
            StepsRecord::class,
            TotalCaloriesBurnedRecord::class,
            Vo2MaxRecord::class,
            WeightRecord::class,
            WheelchairPushesRecord::class
        )
        val READ_PERMISSIONS_BY_CLASS = CLASSES.associateWith { HealthPermission.getReadPermission(it) }
        val PERMISSIONS = READ_PERMISSIONS_BY_CLASS.values.toSet() + BACKGROUND_PERMISSION
        val RECORD_NAMES = mapOf(
            ActiveCaloriesBurnedRecord::class to "Active calories burned",
            BasalBodyTemperatureRecord::class to "Basal body temperature",
            BasalMetabolicRateRecord::class to "Basal metabolic rate",
            BloodGlucoseRecord::class to "Blood glucose",
            BloodPressureRecord::class to "Blood pressure",
            BodyFatRecord::class to "Body fat",
            BodyTemperatureRecord::class to "Body temperature",
            BodyWaterMassRecord::class to "Body water",
            BoneMassRecord::class to "Bone mass",
            CervicalMucusRecord::class to "Cervical mucus",
            CyclingPedalingCadenceRecord::class to "Cycling / Pedaling cadence",
            DistanceRecord::class to "Distance",
            ElevationGainedRecord::class to "Elevation gained",
            ExerciseSessionRecord::class to "Exercise session",
            FloorsClimbedRecord::class to "Floors climbed",
            HeartRateRecord::class to "Heart rate",
            HeartRateVariabilityRmssdRecord::class to "Heart rate variability",
            HeightRecord::class to "Height",
            HydrationRecord::class to "Hydration",
            IntermenstrualBleedingRecord::class to "Intermenstrual bleeding",
            LeanBodyMassRecord::class to "Lean body mass",
            MenstruationFlowRecord::class to "Menstruation flow",
            MenstruationPeriodRecord::class to "Menstruation period",
            NutritionRecord::class to "Nutrition",
            OvulationTestRecord::class to "Ovulation",
            OxygenSaturationRecord::class to "Oxygen saturation",
            PowerRecord::class to "Power",
            RespiratoryRateRecord::class to "Respiratory rate",
            RestingHeartRateRecord::class to "Resting heart rate",
            SexualActivityRecord::class to "Sexual activity",
            SleepSessionRecord::class to "Sleep session",
            SpeedRecord::class to "Speed",
            StepsCadenceRecord::class to "Steps cadence",
            StepsRecord::class to "Steps",
            TotalCaloriesBurnedRecord::class to "Total calories burned",
            Vo2MaxRecord::class to "VO2 max",
            WeightRecord::class to "Weight",
            WheelchairPushesRecord::class to "Wheelchair pushes"
        )

        private val CLASSES_BY_FQN: Map<String, KClass<out Record>> =
            CLASSES.associateBy { it.qualifiedName.orEmpty() }

        /**
         * The supported record class whose qualified name is [fqn], or null if unrecognized.
         * Falls back to [LegacyFqnRecovery] so a view saved under a pre-v1.2.1 build — which
         * persisted an R8-obfuscated class name — still resolves to its real record type instead
         * of breaking after an update reshuffled the obfuscation (issue #56).
         */
        fun classForFqn(fqn: String?): KClass<out Record>? {
            if (fqn.isNullOrEmpty()) return null
            return CLASSES_BY_FQN[fqn]
                ?: LegacyFqnRecovery.realFqn(fqn)?.let { CLASSES_BY_FQN[it] }
        }

        /**
         * Human-readable label for [recordClass]: its registered display name, falling back to
         * the simple then qualified class name, then a generic placeholder. Single source of
         * truth for the record-type label so call sites don't drift in their fallback ordering.
         */
        fun recordLabel(recordClass: KClass<out Record>): String =
            RECORD_NAMES[recordClass] ?: recordClass.simpleName ?: recordClass.qualifiedName ?: "Record"
    }
}
