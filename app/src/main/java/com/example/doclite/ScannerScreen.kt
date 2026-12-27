package com.example.doclite

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.produceState
import androidx.compose.runtime.key
import androidx.camera.core.Camera
import androidx.compose.material3.FilterChip
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.lifecycle.compose.LocalLifecycleOwner

@Composable
fun ScannerScreen(viewModel: ScanViewModel) {
    val context = LocalContext.current
    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { hasCameraPermission = it }
    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetMultipleContents()
    ) { uris: List<Uri> -> viewModel.importImages(uris) }

    val current = viewModel.raw.firstOrNull()
    if (viewModel.cropping && current != null) {
        BackHandler {
            if (viewModel.batch || viewModel.raw.size > 1) viewModel.cropping = false
            else viewModel.discardCurrent()
        }
        key(current) { CropCurrent(viewModel, current) }
        return
    }
    if (viewModel.reviewing && viewModel.pages.isNotEmpty()) {
        BackHandler { viewModel.addMore() }
        ReviewScreen(viewModel)
        return
    }

    if (!hasCameraPermission) {
        LaunchedEffect(Unit) { permissionLauncher.launch(Manifest.permission.CAMERA) }
        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Camera permission is needed to scan documents.")
                Button(onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }) {
                    Text("Grant Camera")
                }
                OutlinedButton(onClick = { picker.launch("image/*") }) { Text("Import Images") }
                QueueButton(viewModel)
            }
        }
        return
    }

    CameraContent(viewModel, onGallery = { picker.launch("image/*") })
}

@Composable
private fun CropCurrent(viewModel: ScanViewModel, path: String) {
    val loaded by produceState<Result<Pair<Bitmap, FloatArray?>>?>(null) {
        value = withContext(Dispatchers.Default) {
            runCatching { loadUpright(File(path)).let { it to suggestCorners(it) } }
        }
    }
    val data = loaded?.getOrNull()
    if (data != null) {
        CropAndFilterScreen(
            imageKey = path,
            sourceBitmap = data.first,
            suggestedCorners = data.second,
            remaining = viewModel.raw.size,
            busy = viewModel.busy,
            selectedFilter = viewModel.filter,
            onFilter = { viewModel.filter = it },
            onRetake = viewModel::discardCurrent,
            onRotate = viewModel::rotateCurrent,
            onAccept = viewModel::accept
        )
    } else {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (loaded == null) Text("Loading image...")
            else Button(onClick = viewModel::discardCurrent) { Text("Couldn't read image. Discard") }
        }
    }
}

/** Goes to whatever is waiting: images to crop, or pages to review. */
@Composable
private fun QueueButton(viewModel: ScanViewModel) {
    if (viewModel.raw.isNotEmpty()) {
        Button(onClick = { viewModel.cropping = true }) { Text("Crop (${viewModel.raw.size})") }
    } else if (viewModel.pages.isNotEmpty()) {
        Button(onClick = { viewModel.review() }) { Text("Review (${viewModel.pages.size})") }
    } else {
        Text("0 pages", color = Color.Gray)
    }
}

@Composable
private fun CameraContent(viewModel: ScanViewModel, onGallery: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var capturing by remember { mutableStateOf(false) }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var torch by remember { mutableStateOf(false) }
    val previewView = remember { PreviewView(context) }
    val imageCapture = remember {
        ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .build()
    }

    // Release the camera as soon as the viewfinder leaves the screen.
    DisposableEffect(lifecycleOwner) {
        val future = ProcessCameraProvider.getInstance(context)
        val preview = Preview.Builder().build()
        var disposed = false
        future.addListener({
            if (!disposed) {
                runCatching {
                    preview.surfaceProvider = previewView.surfaceProvider
                    camera = future.get().bindToLifecycle(
                        lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, imageCapture
                    )
                }.onFailure { viewModel.message = "Camera unavailable" }
            }
        }, ContextCompat.getMainExecutor(context))
        onDispose {
            disposed = true
            if (future.isDone) runCatching { future.get().unbind(preview, imageCapture) }
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(modifier = Modifier.fillMaxSize(), factory = { previewView })

        Row(
            modifier = Modifier.align(Alignment.TopCenter).padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            FilterChip(
                selected = viewModel.batch,
                onClick = { viewModel.batch = !viewModel.batch },
                label = { Text("Batch", color = if (viewModel.batch) Color.Unspecified else Color.White) }
            )
            if (camera?.cameraInfo?.hasFlashUnit() == true) {
                FilterChip(
                    selected = torch,
                    onClick = {
                        torch = !torch
                        camera?.cameraControl?.enableTorch(torch)
                    },
                    label = { Text("Torch", color = if (torch) Color.Unspecified else Color.White) }
                )
            }
        }

        // Bottom controls bar
        Surface(
            color = Color.Black.copy(alpha = 0.55f),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(onClick = onGallery) {
                    Text("Gallery", color = Color.White)
                }

                // Shutter button
                Surface(
                    enabled = !capturing && !viewModel.busy,
                    onClick = {
                        capturing = true
                        val file = viewModel.newImageFile()
                        imageCapture.takePicture(
                            ImageCapture.OutputFileOptions.Builder(file).build(),
                            ContextCompat.getMainExecutor(context),
                            object : ImageCapture.OnImageSavedCallback {
                                override fun onImageSaved(result: ImageCapture.OutputFileResults) {
                                    capturing = false
                                    viewModel.onCaptured(file)
                                }

                                override fun onError(exception: ImageCaptureException) {
                                    capturing = false
                                    file.delete()
                                    Toast.makeText(
                                        context,
                                        "Capture failed: ${exception.message}",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        )
                    },
                    shape = CircleShape,
                    color = if (capturing) Color.Gray else Color.White,
                    modifier = Modifier.size(68.dp)
                ) {}

                QueueButton(viewModel)
            }
        }
    }
}
