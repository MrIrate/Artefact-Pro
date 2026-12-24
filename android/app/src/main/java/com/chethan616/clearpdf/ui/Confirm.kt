package com.chethan616.clearpdf.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.chethan616.clearpdf.ui.theme.Candy

/**
 * Something that changes the document for good, waiting for a yes: a page moved, turned or deleted,
 * a whole element deleted, a page cropped. One is asked at a time, and the dialog is drawn once, in
 * `ClearApp`'s `Dialogs`.
 *
 * Typing, styling, drawing, notes and inserting are not asked about: they are written as they
 * happen. The line is between characters, which are edited freely, and whole things — an element, a
 * page's order, a page's shape — which are not.
 */
data class ConfirmRequest(
    val title: String,
    val confirm: String,
    val dismiss: String,
    val body: String? = null,
    /** The confirm button in tomato: deleting something. */
    val destructive: Boolean = false,
    val icon: ImageVector? = null,
    val accent: Color = Candy.Sky,
)
