/*
 * SPDX-FileCopyrightText: 2026 The UnknownOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.launcher3.icons

import android.content.Context
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.util.Log
import androidx.annotation.WorkerThread
import com.android.launcher3.LauncherPrefs
import com.android.launcher3.LauncherPrefs.Companion.nonRestorableItem
import com.android.launcher3.util.Executors.UI_HELPER_EXECUTOR

/**
 * UnknownOS: the app icons of the U plugin that is on (vendor/unknown/plugins). [state] is kept in
 * our preferences, so that starting the launcher never waits for the plugins app.
 */
class IconPack(
    private val context: Context,
    private val prefs: LauncherPrefs,
    private val onChanged: () -> Unit,
) {
    private class Icons(val state: String, val background: Int, val packages: Set<String>)

    /** Changes whenever the icons change; empty without an icon plugin. */
    @Volatile
    var state: String = prefs.get(PREF_STATE)
        private set

    @Volatile private var icons: Icons? = null

    private val observer =
        object : ContentObserver(UI_HELPER_EXECUTOR.handler) {
            override fun onChange(selfChange: Boolean) = refresh()
        }

    /** Starts to watch for changes; call it when the owner is ready for [onChanged]. */
    fun start() {
        UI_HELPER_EXECUTOR.execute {
            try {
                context.contentResolver.registerContentObserver(URI, true, observer)
            } catch (e: Exception) {
                Log.w(TAG, "No plugins app", e)
            }
            refresh()
        }
    }

    fun close() = context.contentResolver.unregisterContentObserver(observer)

    @WorkerThread
    private fun refresh() {
        val new = query()
        icons = new
        if (new.state == state) return
        state = new.state
        prefs.put(PREF_STATE, new.state)
        onChanged()
    }

    private fun query(): Icons {
        try {
            val result = context.contentResolver.call(URI, "state", null, null)
            val newState = result?.getString("state").orEmpty()
            if (result != null && newState.isNotEmpty()) {
                return Icons(
                    newState,
                    result.getInt("background"),
                    result.getStringArrayList("packages").orEmpty().toSet(),
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "Can't read the icon plugin", e)
        }
        return Icons("", 0, emptySet())
    }

    /** Returns the plugin's icon for this app, or null to use the app's own. */
    @WorkerThread
    fun load(packageName: String): Drawable? {
        if (state.isEmpty()) return null
        val current = icons ?: query().also { icons = it }
        if (packageName !in current.packages) return null
        return try {
            val uri = URI.buildUpon().appendPath(packageName).build()
            val bitmap: Bitmap =
                context.contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it) }
                    ?: return null
            AdaptiveIconDrawable(
                ColorDrawable(current.background),
                BitmapDrawable(context.resources, bitmap),
            )
        } catch (e: Exception) {
            Log.w(TAG, "Can't load the plugin icon of $packageName", e)
            null
        }
    }

    companion object {
        private const val TAG = "IconPack"
        private val URI = Uri.parse("content://org.unknownos.plugins.icons")
        private val PREF_STATE = nonRestorableItem("unknown_icon_pack_state", "")
    }
}
