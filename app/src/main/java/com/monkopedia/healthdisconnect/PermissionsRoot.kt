package com.monkopedia.healthdisconnect

import androidx.activity.compose.rememberLauncherForActivityResult
import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.HealthConnectClient
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.monkopedia.healthdisconnect.R
import com.monkopedia.healthdisconnect.ui.theme.LightGreen
import com.monkopedia.healthdisconnect.ui.theme.DarkOrange
import com.monkopedia.healthdisconnect.ui.theme.Typography
import org.koin.androidx.compose.koinViewModel

internal const val PERMISSIONS_TAG = "HealthDisconnectPermissions"
internal const val CHECKING_PERMISSIONS_TAG = "checking_permissions"

@Composable
fun PermissionsRoot(
    permittedContent: @Composable () -> Unit
) {
    if (BuildConfig.DEMO_MODE) {
        permittedContent()
    } else {
        PermissionsGatedRoot(permittedContent)
    }
}

@Composable
internal fun PermissionsGatedRoot(
    permittedContent: @Composable () -> Unit,
    permissionsViewModel: PermissionsViewModel = koinViewModel(),
    healthDataModel: HealthDataModel = koinViewModel()
) {
    val availabilityStatus = permissionsViewModel.availabilityStatus
    val permissionGrant by permissionsViewModel.permissionGrant.collectAsStateWithLifecycle()
    // The grant may have changed in Health Connect's settings while the screen was away (#94).
    LifecycleResumeEffect(permissionsViewModel) {
        permissionsViewModel.recheck()
        onPauseOrDispose {}
    }
    val permissionsRequest = rememberLauncherForActivityResult(
        contract = permissionsViewModel.requestPermissionActivityContract
    ) {
        Log.d(PERMISSIONS_TAG, "permission_request_result=$it")
        permissionsViewModel.onResult(it)
    }

    if (availabilityStatus == HealthConnectClient.SDK_UNAVAILABLE) {
        NoSdkAvailable()
    } else if (availabilityStatus == HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED) {
        val updateUnavailable by permissionsViewModel.updateUnavailable.collectAsStateWithLifecycle()
        UpdateRequired(updateUnavailable = updateUnavailable) {
            permissionsViewModel.launchUpdate()
        }
    } else {
        when (permissionGrant) {
            // Neither the permitted UI nor its reads may start before the grant check answers (#94).
            PermissionGrant.Unknown -> CheckingPermissions()
            PermissionGrant.Needed ->
                RequestPermissions(onIgnore = { permissionsViewModel.ignorePermissions() }) {
                    Log.d(PERMISSIONS_TAG, "request_permissions_start")
                    permissionsRequest.launch(PermissionsViewModel.PERMISSIONS)
                }
            PermissionGrant.Granted -> {
                LaunchedEffect(Unit) {
                    // refreshMetricsWithData() logs and returns on failure rather than throwing; an
                    // exception escaping this LaunchedEffect kills the process (issue #89).
                    healthDataModel.refreshMetricsWithData()
                }
                permittedContent()
            }
        }
    }
}

@Composable
internal fun CheckingPermissions() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding(),
        contentAlignment = Alignment.Center
    ) {
        CircularProgressIndicator(
            modifier = Modifier.testTag(CHECKING_PERMISSIONS_TAG)
        )
    }
}

@Preview(showBackground = true)
@Composable
fun NoSdkAvailable() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = stringResource(R.string.permissions_no_sdk_title),
            style = Typography.headlineMedium,
            textAlign = TextAlign.Center
        )
        Text(
            text = stringResource(R.string.permissions_no_sdk_body),
            modifier = Modifier.padding(top = 32.dp),
            textAlign = TextAlign.Center
        )
    }
}

@Preview(showBackground = true)
@Composable
fun UpdateRequired(updateUnavailable: Boolean = false, onClick: () -> Unit = {}) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = stringResource(R.string.permissions_update_required_title),
            style = Typography.headlineMedium,
            textAlign = TextAlign.Center
        )
        Button(onClick = onClick, modifier = Modifier.padding(top = 32.dp)) {
            Text(stringResource(R.string.permissions_launch_update))
        }
        if (updateUnavailable) {
            Text(
                text = stringResource(R.string.permissions_update_unavailable),
                modifier = Modifier.padding(top = 16.dp),
                textAlign = TextAlign.Center
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
fun RequestPermissions(onIgnore: () -> Unit = {}, onClick: () -> Unit = {}) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        PermissionRationale()
        Button(onClick = onClick, modifier = Modifier.padding(top = 64.dp)) {
            Text(stringResource(R.string.permissions_grant))
        }
        TextButton(onClick = onIgnore, modifier = Modifier.padding(top = 8.dp)) {
            Text(stringResource(R.string.permissions_ignore))
        }
    }
}

@Composable
fun PermissionRationale() {
    val emphasis = stringResource(R.string.permissions_rationale_emphasis)
    val body = stringResource(R.string.permissions_rationale_body, emphasis, emphasis)
    Text(
        text = buildAnnotatedString {
            append(body)
            val firstIndex = body.indexOf(emphasis)
            if (firstIndex >= 0) {
                addStyle(
                    style = SpanStyle(fontWeight = FontWeight.Bold, color = DarkOrange),
                    start = firstIndex,
                    end = firstIndex + emphasis.length
                )
            }
            val secondIndex = body.indexOf(emphasis, startIndex = (firstIndex + emphasis.length).coerceAtLeast(0))
            if (secondIndex >= 0) {
                addStyle(
                    style = SpanStyle(
                        fontStyle = FontStyle.Italic,
                        fontWeight = FontWeight.Bold,
                        color = LightGreen
                    ),
                    start = secondIndex,
                    end = secondIndex + emphasis.length
                )
            }
        },
        style = Typography.headlineMedium,
        textAlign = TextAlign.Center
    )
}
