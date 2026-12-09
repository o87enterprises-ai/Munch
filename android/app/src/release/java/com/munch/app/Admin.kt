package com.munch.app

import android.app.Activity
import android.view.View

/** Release builds have no test tools. */
@Suppress("UNUSED_PARAMETER")
fun adminViews(activity: Activity, store: Store, refresh: () -> Unit): List<View> = emptyList()
