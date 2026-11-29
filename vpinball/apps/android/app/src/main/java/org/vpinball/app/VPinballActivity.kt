package org.vpinball.app

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.koin.androidx.viewmodel.ext.android.viewModel
import org.vpinball.app.ui.VPinballContent
import org.vpinball.app.ui.screens.landing.LandingScreenViewModel
import org.vpinball.app.ui.theme.AppearanceState

class VPinballActivity : ComponentActivity() {
    val viewModel: VPinballModel by viewModel()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge()
        window.addFlags(FLAG_KEEP_SCREEN_ON)

        VPinballManager.onActivityReady(this)

        VPinballManager.whenReady {
            TableManager.initialize(this)
            AppearanceState.load()
        }

        handleIntent(intent)

        setContent {
            LaunchedEffect(Unit) { viewModel.startSplashTimer() }

            VPinballContent(viewModel = viewModel)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private var hadStoragePermission: Boolean? = null

    override fun onResume() {
        super.onResume()
        if (!BuildConfig.IS_QUEST) return

        val granted = ExternalStorage.hasPermission()
        if (!granted) {
            // Shows the native Quest "All files access" panel (once per session)
            ExternalStorage.requestPermissionIfNeeded(this)
        } else if (hadStoragePermission == false) {
            // Permission was just granted: switch the table list over to /sdcard/vpx
            ExternalStorage.ensureRootDir()
            VPinballManager.whenReady { LandingScreenViewModel.triggerRefresh() }
        } else {
            ExternalStorage.ensureRootDir()
        }
        hadStoragePermission = granted
        if (granted) installBundleIfNeeded()
    }

    /** Portable build: unpack the tables/ROMs/nvram shipped in the APK into /sdcard/vpx (first launch only). */
    private fun installBundleIfNeeded() {
        if (!BundleInstaller.needsInstall(this)) return
        VPinballManager.whenReady {
            lifecycleScope.launch {
                viewModel.showHUD("Installing bundled tables...")
                val installed =
                    BundleInstaller.installIfNeeded(applicationContext) { progress, status ->
                        lifecycleScope.launch { viewModel.updateHUD(progress, status) }
                    }
                viewModel.hideHUD()
                if (installed) LandingScreenViewModel.triggerRefresh()
            }
        }
    }

    override fun onDestroy() {
        VPinballManager.setMainActivity(null)
        super.onDestroy()
    }

    private fun handleIntent(intent: Intent?) {
        intent?.getStringExtra("autoplay")?.let { name ->
            intent.removeExtra("autoplay")
            VPinballManager.whenReady {
                lifecycleScope.launch {
                    val table = TableManager.getInstance().tables.map { list -> list.firstOrNull { it.name == name } }.filterNotNull().first()
                    VPinballManager.play(table)
                }
            }
        }
        val uri = intent?.data ?: return
        LandingScreenViewModel.triggerOpenUri(uri)
    }
}
