package com.davidmenc.storage.ui

import android.Manifest
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.davidmenc.storage.R
import com.davidmenc.storage.api.ComponentLookupRepository
import com.davidmenc.storage.api.ComponentLookupState
import com.davidmenc.storage.api.ComponentSource
import com.davidmenc.storage.api.InventoryBackendClient
import com.davidmenc.storage.api.SaveComponentState
import com.davidmenc.storage.scanner.LabelTextAnalyzer
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun ScannerScreen(
    backendUrl: String,
    onOpenSettings: () -> Unit,
    recentCodes: List<String>,
    onCodeScanned: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    var hasCameraPermission by remember {
        mutableStateOf(context.hasPermission(Manifest.permission.CAMERA))
    }
    var hasRequestedPermission by rememberSaveable { mutableStateOf(false) }

    var lockedCode by rememberSaveable { mutableStateOf<String?>(null) }
    var liveCandidate by remember { mutableStateOf<String?>(null) }
    var lookupState by remember { mutableStateOf<ComponentLookupState>(ComponentLookupState.Idle) }
    var lookupRetryKey by remember { mutableIntStateOf(0) }
    var quantityText by rememberSaveable { mutableStateOf("") }
    var locationText by rememberSaveable { mutableStateOf("") }
    var saveState by remember { mutableStateOf<SaveComponentState>(SaveComponentState.Idle) }
    var justCopied by remember { mutableStateOf(false) }
    var torchEnabled by rememberSaveable { mutableStateOf(false) }
    var hasFlashUnit by remember { mutableStateOf(false) }
    var cameraInstance by remember { mutableStateOf<Camera?>(null) }

    val onCodeLocked: (String) -> Unit = remember(haptic, onCodeScanned) {
        { code ->
            lockedCode = code
            liveCandidate = null
            quantityText = ""
            locationText = ""
            saveState = SaveComponentState.Idle
            justCopied = false
            onCodeScanned(code)
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    }

    val analyzer = remember {
        LabelTextAnalyzer(
            onCandidateChanged = { candidate ->
                mainHandler.post {
                    if (lockedCode == null) {
                        liveCandidate = candidate
                    }
                }
            },
            onCodeConfirmed = { result ->
                mainHandler.post {
                    onCodeLocked(result.code)
                }
            },
        )
    }

    LaunchedEffect(lockedCode) {
        analyzer.setPaused(lockedCode != null)
    }

    LaunchedEffect(lockedCode, lookupRetryKey) {
        val code = lockedCode
        if (code == null) {
            lookupState = ComponentLookupState.Idle
        } else {
            lookupState = ComponentLookupState.Loading
            lookupState = ComponentLookupRepository.lookupLcsc(code)
        }
    }

    LaunchedEffect(justCopied) {
        if (justCopied) {
            delay(1_800L)
            justCopied = false
        }
    }

    DisposableEffect(analyzer) {
        onDispose {
            analyzer.close()
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasCameraPermission = context.hasPermission(Manifest.permission.CAMERA)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasRequestedPermission = true
        hasCameraPermission = granted
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission && !hasRequestedPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        analyzer.recognizeFromUri(
            context = context,
            uri = uri,
            onResult = { result ->
                mainHandler.post {
                    if (result != null) {
                        onCodeLocked(result.code)
                    } else {
                        scope.launch {
                            snackbarHostState.showSnackbar(
                                context.getString(R.string.error_no_code_in_photo),
                            )
                        }
                    }
                }
            },
            onError = {
                mainHandler.post {
                    scope.launch {
                        snackbarHostState.showSnackbar(
                            context.getString(R.string.error_photo_read),
                        )
                    }
                }
            },
        )
    }

    val launchPhotoPicker = {
        photoPickerLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
        )
    }

    val performSave: () -> Unit = {
        val code = lockedCode
        val qty = quantityText.toIntOrNull()
        if (code != null && qty != null) {
            val details = (lookupState as? ComponentLookupState.Found)?.details
            val loc = locationText
            scope.launch {
                saveState = SaveComponentState.Saving
                val result = InventoryBackendClient.saveComponent(
                    baseUrl = backendUrl,
                    source = ComponentSource.LCSC,
                    scannedCode = code,
                    quantity = qty,
                    location = loc,
                    details = details,
                )
                if (result is SaveComponentState.Saved) {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    lockedCode = null
                    liveCandidate = null
                    quantityText = ""
                    locationText = ""
                    saveState = SaveComponentState.Idle
                    justCopied = false
                    snackbarHostState.showSnackbar(
                        context.getString(R.string.saved_db_snackbar, code, result.totalQuantity),
                    )
                } else {
                    saveState = result
                }
            }
        }
    }

    val localNetworkLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted || context.hasLocalNetworkPermission()) {
            performSave()
        } else {
            saveState = SaveComponentState.Error(
                context.getString(R.string.local_network_permission_denied),
            )
        }
    }

    val copyCode: (String) -> Unit = { code ->
        context.copyToClipboard("C-Code", code)
        justCopied = true
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        scope.launch {
            snackbarHostState.showSnackbar(context.getString(R.string.copied_snackbar, code))
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        if (hasCameraPermission) {
            CameraPreviewSurface(
                analyzer = analyzer,
                targetResolution = Size(1280, 720),
                onCameraReady = { camera ->
                    cameraInstance = camera
                    hasFlashUnit = camera.cameraInfo.hasFlashUnit()
                    if (hasFlashUnit) {
                        camera.cameraControl.enableTorch(torchEnabled)
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )

            ViewfinderOverlay(
                isLocked = lockedCode != null,
                hasCandidate = liveCandidate != null,
                hintText = stringResource(R.string.viewfinder_hint),
                isSquare = false,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            val activity = context.findActivity()
            val canRequestAgain = !hasRequestedPermission ||
                (activity != null && ActivityCompat.shouldShowRequestPermissionRationale(
                    activity,
                    Manifest.permission.CAMERA,
                ))

            CameraPermissionEmptyState(
                canRequestAgain = canRequestAgain,
                onRequestPermission = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                onOpenSettings = { context.openAppSettings() },
                onPickPhoto = launchPhotoPicker,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = 160.dp),
            )
        }

        TopControlsBar(
            statusText = stringResource(
                if (lockedCode != null) R.string.status_locked else R.string.status_scanning,
            ),
            isLocked = lockedCode != null,
            showTorch = hasCameraPermission && hasFlashUnit,
            torchEnabled = torchEnabled,
            onToggleTorch = {
                val next = !torchEnabled
                torchEnabled = next
                cameraInstance?.cameraControl?.enableTorch(next)
            },
            onPickPhoto = launchPhotoPicker,
            onOpenSettings = onOpenSettings,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
        )

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 68.dp, start = 16.dp, end = 16.dp),
        )

        BottomResultSheet(
            extractedLabel = stringResource(R.string.extracted_code_label),
            fieldBadge = null,
            promptText = stringResource(R.string.point_camera_prompt),
            formatHintText = stringResource(R.string.format_hint),
            lockedValue = lockedCode,
            liveCandidate = liveCandidate,
            lookupState = lookupState,
            quantityText = quantityText,
            onQuantityChange = {
                quantityText = it
                if (saveState !is SaveComponentState.Idle) {
                    saveState = SaveComponentState.Idle
                }
            },
            locationText = locationText,
            onLocationChange = {
                locationText = it
                if (saveState !is SaveComponentState.Idle) {
                    saveState = SaveComponentState.Idle
                }
            },
            saveState = saveState,
            onSaveToDatabase = {
                if (!context.hasLocalNetworkPermission() &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN
                ) {
                    localNetworkLauncher.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
                } else {
                    performSave()
                }
            },
            recentValues = recentCodes,
            justCopied = justCopied,
            onCopy = copyCode,
            onScanNext = {
                lockedCode = null
                liveCandidate = null
                quantityText = ""
                locationText = ""
                saveState = SaveComponentState.Idle
                justCopied = false
            },
            onRetryLookup = { lookupRetryKey++ },
            onSelectRecent = { code ->
                lockedCode = code
                quantityText = ""
                locationText = ""
                saveState = SaveComponentState.Idle
                justCopied = false
                copyCode(code)
            },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth(),
        )
    }
}
