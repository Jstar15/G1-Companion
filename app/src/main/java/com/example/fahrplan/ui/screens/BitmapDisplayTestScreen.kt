package com.example.fahrplan.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.fahrplan.core.G1
import com.example.fahrplan.core.G1BitmapRenderer
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BitmapDisplayTestScreen(
    g1: G1?,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()

    // IMPORTANT:
    // Start with ordinary Latin characters.
    val testText = remember {
        "สวัสดีครับ"
    }

    var status by remember {
        mutableStateOf("Ready to send bitmap")
    }

    var isSending by remember {
        mutableStateOf(false)
    }

    var hasAutoSent by remember {
        mutableStateOf(false)
    }

    fun sendBitmap() {
        if (g1 == null) {
            status = "G1 device not connected"
            return
        }

        scope.launch {
            isSending = true

            try {
                // ---------------------------------------------------------
                // 1. Render actual 576x136 1-bit BMP
                // ---------------------------------------------------------

                status = "Rendering $testText..."

                val bmp = G1BitmapRenderer.createTextBmp(
                    text = testText,
                    textSize = 32f
                )

                status = "BMP generated: ${bmp.size} bytes"

                // ---------------------------------------------------------
                // 2. Send actual BMP to G1
                // ---------------------------------------------------------

                status = "Sending BMP to glasses..."

                val success = g1.displayBitmap(bmp)

                status = if (success) {
                    "Bitmap sent successfully"
                } else {
                    "Bitmap transfer failed"
                }

            } catch (t: Throwable) {

                status =
                    "Failed: ${t.message ?: t::class.java.simpleName}"

            } finally {
                isSending = false
            }
        }
    }

    LaunchedEffect(g1) {
        if (g1 != null && !hasAutoSent) {
            hasAutoSent = true
            sendBitmap()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text("G1 Bitmap Test")
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                }
            )
        }
    ) { padding ->

        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .padding(16.dp),

            horizontalAlignment = Alignment.CenterHorizontally,

            verticalArrangement = Arrangement.Center
        ) {

            Text(
                text = testText,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )

            Spacer(
                modifier = Modifier.height(12.dp)
            )

            Text(
                text = status,
                style = MaterialTheme.typography.bodyLarge
            )

            Spacer(
                modifier = Modifier.height(24.dp)
            )

            Button(
                onClick = {
                    sendBitmap()
                },
                enabled = !isSending,
                modifier = Modifier.fillMaxWidth()
            ) {

                if (isSending) {

                    CircularProgressIndicator(
                        modifier = Modifier.height(18.dp),
                        strokeWidth = 2.dp
                    )

                } else {

                    Text("Send Bitmap")
                }
            }

            Spacer(
                modifier = Modifier.height(12.dp)
            )

            Text(
                text = "Testing 576 × 136 monochrome BMP",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}