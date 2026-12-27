package com.example.doclite

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.platform.LocalContext
import android.widget.Toast
import androidx.activity.viewModels
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier

enum class AppTab { READER, SCANNER }

class MainActivity : ComponentActivity() {

    private var incomingPdfUri by mutableStateOf<Uri?>(null)

    private val scanner by viewModels<ScanViewModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // After a rotation the saved UI state wins over the original intent.
        if (savedInstanceState == null) incomingPdfUri = extractPdfUri(intent)

        setContent {
            val colors = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()
            MaterialTheme(colorScheme = colors) {
                DocLiteApp(
                    scanner = scanner,
                    initialPdfUri = incomingPdfUri,
                    onConsumeInitialPdf = { incomingPdfUri = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractPdfUri(intent)?.let { incomingPdfUri = it }
    }

    private fun extractPdfUri(intent: Intent?): Uri? {
        return if (intent?.action == Intent.ACTION_VIEW && intent.data != null) {
            intent.data
        } else {
            null
        }
    }
}

@Composable
fun DocLiteApp(
    scanner: ScanViewModel,
    initialPdfUri: Uri?,
    onConsumeInitialPdf: () -> Unit
) {
    var activeTab by rememberSaveable { mutableStateOf(AppTab.READER) }
    var activePdfUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    val tabState = rememberSaveableStateHolder()
    val context = LocalContext.current

    fun showPdf(uri: Uri) {
        activePdfUri = uri
        activeTab = AppTab.READER
    }

    LaunchedEffect(initialPdfUri) {
        initialPdfUri?.let {
            showPdf(it)
            onConsumeInitialPdf()
        }
    }
    LaunchedEffect(scanner.savedPdf) {
        scanner.savedPdf?.let {
            showPdf(it)
            scanner.savedPdf = null
        }
    }
    LaunchedEffect(scanner.message) {
        scanner.message?.let {
            Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
            scanner.message = null
        }
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = activeTab == AppTab.READER,
                    onClick = { activeTab = AppTab.READER },
                    icon = { Icon(Icons.Default.Menu, contentDescription = "PDF Reader") },
                    label = { Text("Reader") }
                )
                NavigationBarItem(
                    selected = activeTab == AppTab.SCANNER,
                    onClick = { activeTab = AppTab.SCANNER },
                    icon = { Icon(Icons.Default.Add, contentDescription = "Scanner") },
                    label = { Text("Scan") }
                )
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            tabState.SaveableStateProvider(activeTab) {
                when (activeTab) {
                    AppTab.READER -> key(activePdfUri) {
                        PdfReaderScreen(
                            pdfUri = activePdfUri,
                            tools = scanner,
                            onSelectPdf = { activePdfUri = it },
                            onSwitchToScanner = { activeTab = AppTab.SCANNER }
                        )
                    }
                    AppTab.SCANNER -> ScannerScreen(scanner)
                }
            }
        }
    }
}
