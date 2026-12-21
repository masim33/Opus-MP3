package com.audiosuite.player

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Store.init(this)
    }
}

/** A file opened from another app, waiting for the player service to be ready. */
var pendingUri: Uri? by mutableStateOf(null)

fun rescan(ctx: Context, scope: CoroutineScope, useCache: Boolean) {
    if (Store.scanning) return
    Store.scanning = true
    Store.scanCount = 0
    val app = ctx.applicationContext
    scope.launch {
        try {
            val cache = if (useCache) Store.tracks.associateBy { it.key } else emptyMap()
            val res = withContext(Dispatchers.IO) {
                Scanner.scan(app, Store.folders, cache) { n -> Store.scanCount = n }
            }
            Store.replaceTracks(res)
        } finally {
            Store.scanning = false
        }
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        setContent {
            AppTheme { Root() }
        }
        handleIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        Hub.connect(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(i: Intent?) {
        if (i?.action == Intent.ACTION_VIEW && i.data != null) {
            pendingUri = i.data
        }
    }
}
