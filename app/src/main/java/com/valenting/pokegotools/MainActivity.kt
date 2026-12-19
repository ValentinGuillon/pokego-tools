package com.valenting.pokegotools

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.valenting.pokegotools.ui.PokegoApp
import com.valenting.pokegotools.ui.theme.PokegoTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            PokegoTheme {
                PokegoApp()
            }
        }
    }
}
