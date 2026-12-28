package com.raystatic.hinglishcaps

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.raystatic.hinglishcaps.ui.HinglishCapsScreen
import com.raystatic.hinglishcaps.ui.theme.HinglishCapsTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            HinglishCapsTheme {
                HinglishCapsScreen()
            }
        }
    }
}
