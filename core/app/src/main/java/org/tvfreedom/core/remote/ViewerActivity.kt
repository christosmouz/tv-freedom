package org.tvfreedom.core.remote

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.MediaController
import android.widget.TextView
import android.widget.VideoView
import androidx.core.content.res.ResourcesCompat
import org.tvfreedom.core.R
import org.tvfreedom.core.data.Prefs
import org.tvfreedom.core.dream.Scene
import org.tvfreedom.core.photos.KeptPhotos
import org.tvfreedom.core.photos.upright
import java.io.File
import kotlin.concurrent.thread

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
            val image = runCatching { upright(file, 2600) }.getOrNull()
            if (image == null) {
                finish()
                return
            }
            root.addView(ImageView(this).apply { setImageBitmap(image); scaleType = ImageView.ScaleType.FIT_CENTER }, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            val dp = resources.displayMetrics.density
            val place = FrameLayout.LayoutParams(WRAP_CONTENT, (48 * dp).toInt(), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
            root.addView(keepButton(file), place.apply { bottomMargin = (40 * dp).toInt() })
        }
        setContentView(root)
    }

    /** Puts a copy of the photo among the screensaver's own. White, because it has the highlight: it is the only button here. */
    private fun keepButton(file: File) = TextView(this).apply {
        val dp = resources.displayMetrics.density
        text = "Keep for the screensaver"
        textSize = 17f
        typeface = ResourcesCompat.getFont(context, R.font.inter_semibold)
        gravity = Gravity.CENTER
        setTextColor(0xFF1C2333.toInt())
        setPadding((24 * dp).toInt(), 0, (24 * dp).toInt(), 0)
        background = GradientDrawable().apply { cornerRadius = 24 * dp; setColor(0xFFF5F5F7.toInt()) }
        isFocusable = true
        isClickable = true
        defaultFocusHighlightEnabled = false
        setOnClickListener {
            setOnClickListener(null)
            thread {
                val done = KeptPhotos.keep(applicationContext, file)
                runOnUiThread {
                    text = when (done) {
                        KeptPhotos.Kept.Yes -> if (Prefs.of(applicationContext).screensaver == Scene.Photos.id) "Kept" else "Kept. Choose Your photos under Screensaver to see it"
                        KeptPhotos.Kept.Full -> "No room for more. Remove some in Settings, under Screensaver"
                        KeptPhotos.Kept.Unreadable -> "This photo could not be kept"
                    }
                    animate().alpha(0f).setStartDelay(6_000).setDuration(600).withEndAction { visibility = View.GONE }
                }
            }
        }
        post { requestFocus() }
    }

    companion object {
        fun file(context: Context) = File(File(context.cacheDir, "show").apply { mkdirs() }, "current")
    }
}
