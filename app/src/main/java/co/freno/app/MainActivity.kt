package co.freno.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import co.freno.app.ui.FrenoRoot
import co.freno.app.ui.FrenoViewModel
import co.freno.app.ui.theme.FrenoTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            FrenoTheme {
                val vm: FrenoViewModel = viewModel(factory = FrenoViewModel.Factory)
                val state by vm.state.collectAsStateWithLifecycle()
                FrenoRoot(state, vm)
            }
        }
    }
}
