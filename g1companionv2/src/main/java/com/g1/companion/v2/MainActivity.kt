package com.g1.companion.v2

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import com.g1.companion.v2.services.G1CompanionService
import com.g1.companion.v2.ui.G1CompanionV2App
import com.g1.companion.v2.ui.theme.G1CompanionV2Theme
import com.g1.companion.v2.utils.PermissionUtils

class MainActivity : ComponentActivity() {

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        startCompanionService()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        requestPermissionLauncher.launch(PermissionUtils.getRequiredPermissions())

        setContent {
            G1CompanionV2Theme {
                G1CompanionV2App()
            }
        }
    }

    private fun startCompanionService() {
        runCatching {
            val intent = Intent(this, G1CompanionService::class.java)
            startService(intent)
        }
    }
}
