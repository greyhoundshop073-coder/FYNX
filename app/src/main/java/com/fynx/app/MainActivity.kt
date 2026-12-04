package com.fynx.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.fynx.app.ui.AuthState
import com.fynx.app.ui.FynxApp
import com.fynx.app.ui.FynxAuthStore
import com.fynx.app.ui.FynxDeepLinkDestination
import com.fynx.app.ui.FynxDeepLinkParser
import com.fynx.app.ui.FynxNotificationDeviceManager
import com.fynx.app.ui.FynxNotificationFoundation
import com.fynx.app.ui.FynxTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val activityScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val deepLinkDestinationState = mutableStateOf<FynxDeepLinkDestination?>(null)
    private val deepLinkRequestId = mutableLongStateOf(0L)
    private val notificationPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) registerNotificationTokenIfSignedIn()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // The launch surface is deliberately black and appears before FynxTheme.
        // Pin light system icons for this short splash interval; FynxTheme takes
        // ownership of both bar appearances as soon as the app UI is composed.
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        updateDeepLink(intent?.data?.toString())
        FynxNotificationFoundation.createChannels(this)
        registerNotificationTokenIfSignedIn()

        setContent {
            var showLaunch by rememberSaveable { mutableStateOf(true) }
            LaunchedEffect(Unit) {
                delay(1100)
                showLaunch = false
            }
            if (showLaunch) {
                FynxLaunchScreen()
            } else {
                FynxTheme {
                    FynxApp(
                        deepLinkDestination = deepLinkDestinationState.value,
                        deepLinkRequestId = deepLinkRequestId.longValue
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        updateDeepLink(intent.data?.toString())
    }

    private fun updateDeepLink(rawUri: String?) {
        val normalized = rawUri?.trim()?.takeIf { it.isNotEmpty() }
        // A repeated URI is still a new navigation request. Users can leave Home,
        // then open the same fynx://home link again. The destination object can compare
        // equal to the previous value, so advance a request ID for every new intent.
        deepLinkDestinationState.value = FynxDeepLinkParser.parse(normalized?.let(android.net.Uri::parse))
        deepLinkRequestId.longValue += 1L
    }

    override fun onDestroy() {
        activityScope.cancel()
        super.onDestroy()
    }

    private fun registerNotificationTokenIfSignedIn() {
        if (FynxAuthStore.load(this).state != AuthState.SIGNED_IN) return

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }

        activityScope.launch {
            FynxNotificationDeviceManager.registerCurrentToken(this@MainActivity)
        }
    }
}

@Composable
private fun FynxLaunchScreen() {
    Box(
        modifier = Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding(),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Image(
                painter = painterResource(com.fynx.app.R.drawable.ic_fynx_logo),
                contentDescription = "FYNX",
                modifier = Modifier.size(104.dp)
            )
            Spacer(Modifier.height(18.dp))
            androidx.compose.material3.Text(
                "FYNX",
                color = Color.White,
                style = androidx.compose.material3.MaterialTheme.typography.headlineMedium,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
            )
        }
    }
}
