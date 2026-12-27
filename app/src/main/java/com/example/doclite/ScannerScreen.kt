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
    val imagePickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? -> uri?.let(viewModel::importImage) }

    val pending = viewModel.pending
    if (pending != null) {
        BackHandler { viewModel.discardPending() }
        val preview by produceState<Result<Bitmap>?>(null, pending) {
            value = null
            value = withContext(Dispatchers.IO) { runCatching { loadUpright(File(pending)) } }
        }
        val bitmap = preview?.getOrNull()
        if (bitmap != null) {
            CropAndFilterScreen(
                imageKey = pending,
                sourceBitmap = bitmap,
                pageCountInQueue = viewModel.pages.size,
                busy = viewModel.busy,
                onRetake = viewModel::discardPending,
                onAccept = viewModel::accept
            )
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (preview == null) {
                    Text("Loading image...")
                } else {
                    Button(onClick = viewModel::discardPending) { Text("Couldn't read image. Go back") }
                }
            }
        }
        return
    }

    if (!hasCameraPermission) {
        LaunchedEffect(Unit) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
        Box(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    "Camera permission is needed to scan documents.",
                    style = MaterialTheme.typography.bodyLarge
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }) {
                        Text("Grant Camera")
                    }
                    OutlinedButton(onClick = { imagePickerLauncher.launch("image/*") }) {
                        Text("Import Image")
                    }
                }
                if (viewModel.pages.isNotEmpty()) {
                    Button(enabled = !viewModel.busy, onClick = { viewModel.saveQueued() }) {
                        Text("Save (${viewModel.pages.size})")
                    }
                }
            }
        }
        return
    }

    CameraContent(viewModel, onGallery = { imagePickerLauncher.launch("image/*") })
}

@Composable
private fun CameraContent(viewModel: ScanViewModel, onGallery: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var capturing by remember { mutableStateOf(false) }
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
                    future.get().bindToLifecycle(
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

                if (viewModel.pages.isNotEmpty()) {
                    Button(enabled = !viewModel.busy, onClick = { viewModel.saveQueued() }) {
                        Text(if (viewModel.busy) "..." else "Save (${viewModel.pages.size})")
                    }
                } else {
                    Text("0 pages", color = Color.LightGray)
                }
            }
        }
    }
}
