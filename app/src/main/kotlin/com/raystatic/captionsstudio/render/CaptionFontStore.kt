package com.raystatic.captionsstudio.render

import android.content.Context
import android.graphics.Typeface

class CaptionFontStore(context: Context) {
    private val assets = context.assets

    val poppinsBlack: Typeface by lazy {
        loadOrFallback("fonts/Poppins-Black.ttf", Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD))
    }
    val poppinsExtraBold: Typeface by lazy {
        loadOrFallback("fonts/Poppins-ExtraBold.ttf", Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD))
    }
    val poppinsBold: Typeface by lazy {
        loadOrFallback("fonts/Poppins-Bold.ttf", Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD))
    }
    val poppinsSemiBold: Typeface by lazy {
        loadOrFallback("fonts/Poppins-SemiBold.ttf", Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD))
    }
    val playfairBoldItalic: Typeface by lazy {
        loadOrFallback("fonts/PlayfairDisplay-BoldItalic.ttf", Typeface.create(Typeface.SERIF, Typeface.BOLD_ITALIC))
    }

    private fun loadOrFallback(path: String, fallback: Typeface): Typeface =
        try {
            Typeface.createFromAsset(assets, path)
        } catch (_: Throwable) {
            fallback
        }
}
