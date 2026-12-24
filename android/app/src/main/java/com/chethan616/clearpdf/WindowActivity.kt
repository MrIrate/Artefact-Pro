package com.chethan616.clearpdf

/**
 * A document's own Android task, used for split screen and for separate PDF cards in Recents.
 * It shares the main activity's UI but has its own reader state. Closing the document ends the task.
 */
class WindowActivity : MainActivity()
