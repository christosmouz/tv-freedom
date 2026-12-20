package org.tvfreedom.core.remote

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.MediaController
import android.widget.VideoView
import java.io.File

/**
 * Shows the photo or video a paired phone just sent. It only ever opens the
 * one file the remote saved in this app's own storage, so another app
 * starting it sees whatever the owner sent last and nothing else.
 */
class ViewerActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        show()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        show()
    }

    /** Closed by the owner: what was sent goes with it, so nothing can bring it back on screen later. */
    override fun onDestroy() {
        if (isFinishing) file(this).parentFile?.listFiles()?.forEach { it.delete() }
        super.onDestroy()
    }

    private fun show() {
        val file = file(this)
        val video = File(file.parentFile, "kind").takeIf { it.exists() }?.readText()?.startsWith("video") == true
        val root = FrameLayout(this).apply { setBackgroundColor(0xFF101014.toInt()) }
        if (!file.exists()) {
            finish()
            return
        }
        if (video) {
            val view = VideoView(this)
            view.setVideoPath(file.path)
            view.setMediaController(MediaController(this).also { it.setAnchorView(view) })
            view.setOnPreparedListener { view.start() }
            view.setOnErrorListener { _, _, _ -> finish(); true }
            root.addView(view, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER))
            view.requestFocus()
        } else {
            val image = runCatching { photo(file) }.getOrNull()
            if (image == null) {
                finish()
                return
            }
            root.addView(ImageView(this).apply { setImageBitmap(image); scaleType = ImageView.ScaleType.FIT_CENTER }, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }
        setContentView(root)
    }

    /** The photo at a size a TV can hold, turned the way the phone held it. */
    private fun photo(file: File): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        var sample = 1
        while (bounds.outWidth / sample > 2600 || bounds.outHeight / sample > 2600) sample *= 2
        val image = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val turn = when (runCatching { ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) }.getOrDefault(1)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        return if (turn == 0f) image else Bitmap.createBitmap(image, 0, 0, image.width, image.height, Matrix().apply { postRotate(turn) }, true)
    }

    companion object {
        fun file(context: Context) = File(File(context.cacheDir, "show").apply { mkdirs() }, "current")
    }
}
