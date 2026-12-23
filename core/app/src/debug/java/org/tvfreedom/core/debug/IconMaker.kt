package org.tvfreedom.core.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.AdaptiveIconDrawable
import android.util.Log
import java.io.File
import kotlin.concurrent.thread

/**
 * Makes the pictures Get apps shows for apps that are not installed yet. Send
 *
 *     adb shell am broadcast -n org.tvfreedom.core/.debug.IconMaker
 *
 * once to make its folders, put the makers' own app files in `icons-in` under
 * this app's external files, send it again, and copy `icons-out` to
 * `assets/icons`. The files are read, never installed.
 */
class IconMaker : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val done = goAsync()
        thread {
            val out = File(context.getExternalFilesDir(null), "icons-out").apply { mkdirs() }
            val pm = context.packageManager
            val from = File(context.getExternalFilesDir(null), "icons-in").apply { mkdirs() }
            from.listFiles().orEmpty().filter { it.extension == "apk" }.forEach { file ->
                runCatching {
                    val info = pm.getPackageArchiveInfo(file.path, 0)!!
                    val app = info.applicationInfo!!.also { it.sourceDir = file.path; it.publicSourceDir = file.path }
                    val icon = app.loadIcon(pm)
                    val bitmap = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(bitmap)
                    if (icon is AdaptiveIconDrawable) {
                        // The middle two thirds of the layers, square: Get apps rounds the corners itself.
                        val edge = SIZE / 4
                        for (layer in listOfNotNull(icon.background, icon.foreground)) {
                            layer.setBounds(-edge, -edge, SIZE + edge, SIZE + edge)
                            layer.draw(canvas)
                        }
                    } else {
                        icon.setBounds(0, 0, SIZE, SIZE)
                        icon.draw(canvas)
                    }
                    File(out, "${info.packageName}.webp").outputStream().use {
                        @Suppress("DEPRECATION")
                        bitmap.compress(Bitmap.CompressFormat.WEBP, 88, it)
                    }
                    Log.i("tvf-icons", info.packageName)
                }.onFailure { Log.w("tvf-icons", "${file.name}: ${it.message}") }
            }
            Log.i("tvf-icons", "done")
            done.finish()
        }
    }

    private companion object {
        const val SIZE = 128
    }
}
