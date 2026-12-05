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
import com.davidmenc.storage.scanner.DataMatrixAnalyzer
import com.davidmenc.storage.scanner.DataMatrixParseResult
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun DataMatrixScannerScreen(
    backendUrl: String,
    onOpenSettings: () -> Unit,
    recentParts: List<String>,
    onPartScanned: (String) -> Unit,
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

    var lockedPart by rememberSaveable { mutableStateOf<String?>(null) }
    var lockedFieldPrefix by rememberSaveable { mutableStateOf<String?>(null) }
    var lookupState by remember { mutableStateOf<ComponentLookupState>(ComponentLookupState.Idle) }
    var lookupRetryKey by remember { mutableIntStateOf(0) }
    var quantityText by rememberSaveable { mutableStateOf("") }
    var locationText by rememberSaveable { mutableStateOf("") }
    var saveState by remember { mutableStateOf<SaveComponentState>(SaveComponentState.Idle) }
    var unrecognizedNotice by remember { mutableStateOf(false) }
    var justCopied by remember { mutableStateOf(false) }
    var torchEnabled by rememberSaveable { mutableStateOf(false) }
    var hasFlashUnit by remember { mutableStateOf(false) }
    var cameraInstance by remember { mutableStateOf<Camera?>(null) }

    val onPartLocked: (DataMatrixParseResult) -> Unit = remember(haptic, onPartScanned) {
        { result ->
            lockedPart = result.partNumber
            lockedFieldPrefix = result.fieldPrefix
            quantityText = result.quantity?.filter { it.isDigit() }.orEmpty()
            locationText = ""
            saveState = SaveComponentState.Idle
            unrecognizedNotice = false
            justCopied = false
            onPartScanned(result.partNumber)
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    }

    val analyzer = remember {
        DataMatrixAnalyzer(
            onPartNumberFound = { result ->
                mainHandler.post {
                    onPartLocked(result)
                }
            },
            onUnrecognizedDataMatrix = {
                mainHandler.post {
                    if (lockedPart == null) {
                        unrecognizedNotice = true
                    }
                }
            },
        )
    }

    LaunchedEffect(lockedPart) {
        analyzer.setPaused(lockedPart != null)
    }

    LaunchedEffect(lockedPart, lookupRetryKey) {
        val part = lockedPart
        if (part == null) {
            lookupState = ComponentLookupState.Idle
        } else {
            lookupState = ComponentLookupState.Loading
            lookupState = ComponentLookupRepository.lookupMouser(part)
        }
    }

    LaunchedEffect(unrecognizedNotice) {
        if (unrecognizedNotice) {
            delay(2_000L)
            unrecognizedNotice = false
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
            onResult = { result, sawDataMatrix ->
                mainHandler.post {
                    if (result != null) {
                        onPartLocked(result)
                    } else {
                        val messageRes = if (sawDataMatrix) {
                            R.string.dm_error_no_part_in_barcode
                        } else {
                            R.string.dm_error_no_barcode_in_photo
                        }
                        scope.launch {
                            snackbarHostState.showSnackbar(context.getString(messageRes))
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
        val part = lockedPart
        val qty = quantityText.toIntOrNull()
        if (part != null && qty != null) {
            val details = (lookupState as? ComponentLookupState.Found)?.details
            val loc = locationText
            scope.launch {
                saveState = SaveComponentState.Saving
                val result = InventoryBackendClient.saveComponent(
                    baseUrl = backendUrl,
                    source = ComponentSource.MOUSER,
                    scannedCode = part,
                    quantity = qty,
                    location = loc,
                    details = details,
                )
                if (result is SaveComponentState.Saved) {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    lockedPart = null
                    lockedFieldPrefix = null
                    quantityText = ""
                    locationText = ""
                    saveState = SaveComponentState.Idle
                    unrecognizedNotice = false
                    justCopied = false
                    snackbarHostState.showSnackbar(
                        context.getString(R.string.saved_db_snackbar, part, result.totalQuantity),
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

    val copyPart: (String) -> Unit = { part ->
        context.copyToClipboard("Part Number", part)
        justCopied = true
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        scope.launch {
            snackbarHostState.showSnackbar(context.getString(R.string.copied_snackbar, part))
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
                targetResolution = Size(1920, 1080),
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
                isLocked = lockedPart != null,
                hasCandidate = unrecognizedNotice,
                hintText = stringResource(R.string.dm_viewfinder_hint),
                isSquare = true,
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
                if (lockedPart != null) R.string.status_part_found else R.string.status_scanning,
            ),
            isLocked = lockedPart != null,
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
            extractedLabel = stringResource(R.string.dm_extracted_part_label),
            fieldBadge = lockedFieldPrefix?.let { stringResource(R.string.dm_field_badge, it) },
            promptText = stringResource(R.string.dm_point_camera_prompt),
            formatHintText = stringResource(
                if (unrecognizedNotice) {
                    R.string.dm_unrecognized_live
                } else {
                    R.string.dm_format_hint
                },
            ),
            lockedValue = lockedPart,
            liveCandidate = null,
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
            recentValues = recentParts,
            justCopied = justCopied,
            onCopy = copyPart,
            onScanNext = {
                lockedPart = null
                lockedFieldPrefix = null
                quantityText = ""
                locationText = ""
                saveState = SaveComponentState.Idle
                unrecognizedNotice = false
                justCopied = false
            },
            onRetryLookup = { lookupRetryKey++ },
            onSelectRecent = { part ->
                lockedPart = part
                lockedFieldPrefix = null
                quantityText = ""
                locationText = ""
                saveState = SaveComponentState.Idle
                justCopied = false
                copyPart(part)
            },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth(),
        )
    }
}
