package com.chethan616.clearpdf.ui.viewer

import android.view.Window

/** Set the reader window's brightness and return a way to restore its previous value. */
internal fun overrideReaderBrightness(window: Window, level: Float): () -> Unit {
    val previous = window.attributes.screenBrightness
    window.attributes = window.attributes.apply { screenBrightness = level }
    return { window.attributes = window.attributes.apply { screenBrightness = previous } }
}
