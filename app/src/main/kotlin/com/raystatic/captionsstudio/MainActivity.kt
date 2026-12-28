package com.raystatic.captionsstudio

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.raystatic.captionsstudio.ui.CaptionsStudioScreen
import com.raystatic.captionsstudio.ui.theme.CaptionsStudioTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            CaptionsStudioTheme {
                CaptionsStudioScreen()
            }
        }
    }
}
