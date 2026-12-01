package io.github.recall

import android.net.ConnectivityManager
import android.net.Network
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.lifecycleScope
import io.github.recall.ui.AppScreen
import io.github.recall.ui.MainViewModel
import io.github.recall.ui.RecallTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()
    private var ticker: Job? = null
    private val network = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { runOnUiThread { viewModel.sync.requestIfStale(60) } }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent { RecallTheme { AppScreen(viewModel) } }
    }

    override fun onStart() {
        super.onStart()
        // Like the desktop: sync on return (at most once a minute) and every two minutes.
        viewModel.sync.requestIfStale(60)
        ticker = lifecycleScope.launch {
            while (true) {
                delay(120_000)
                viewModel.sync.request()
            }
        }
        runCatching { getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(network) }
    }

    override fun onStop() {
        ticker?.cancel()
        runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(network) }
        viewModel.saveCache()
        viewModel.audio.stop()
        super.onStop()
    }
}
