package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.example.ui.IdeViewModel
import com.example.ui.PyPocketApp

class MainActivity : ComponentActivity() {
    private val ideViewModel: IdeViewModel by viewModels()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            PyPocketApp(viewModel = ideViewModel)
        }
    }

    override fun onStop() {
        ideViewModel.saveAllFiles()
        super.onStop()
    }
}
