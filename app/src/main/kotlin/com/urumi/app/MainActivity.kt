package com.urumi.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.urumi.app.models.DownloadService
import com.urumi.app.ui.UrumiRoot

class MainActivity : ComponentActivity() {
    private val app get() = application as UrumiApp

    // The download starts whether or not the notification permission is granted.
    private val askNotifications =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { DownloadService.start(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) intent?.data?.let(app.auth::handleLink)
        setContent { UrumiRoot(app, onDownload = ::startDownload) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.data?.let(app.auth::handleLink)
    }

    override fun onResume() {
        super.onResume()
        app.auth.refresh()
    }

    private fun startDownload() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            DownloadService.start(this)
        }
    }
}
