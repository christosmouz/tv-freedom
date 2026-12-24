package org.tvfreedom.core.tv

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.tvfreedom.core.home.HomeActivity
import org.tvfreedom.core.ui.PageColors
import org.tvfreedom.core.ui.pagesFor
import org.tvfreedom.core.ui.veilOf
import org.tvfreedom.core.data.Prefs
import org.tvfreedom.core.home.TvApp
import org.tvfreedom.core.home.loadApps
import org.tvfreedom.core.shield.CutOffScreen
import org.tvfreedom.core.ui.Backdrop
import org.tvfreedom.core.ui.Looks
import org.tvfreedom.core.ui.PageSwitch
import org.tvfreedom.core.ui.TvfTheme

/** Lock down this TV, and the two pages it leads to. Opened from Settings. */
class LockdownActivity : ComponentActivity() {
    private enum class Page { Lockdown, Cleanup, CutOff }

    /** Counts returns to this screen, so what was changed elsewhere is read again. */
    private var resumes by mutableStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = Prefs.of(this)
        setContent {
            TvfTheme(prefs.textSize.factor) {
                var page by remember { mutableStateOf(Page.Lockdown) }
                Backdrop(Looks.byId(prefs.look), veil = veilOf(pagesFor(prefs, page))) {
                    PageSwitch(page, Modifier.fillMaxSize(), back = { _, to -> to == Page.Lockdown }) { shown ->
                        PageColors(pagesFor(prefs, shown)) { when (shown) {
                            Page.Lockdown -> LockdownScreen(resumes, { page = Page.Cleanup }, { page = Page.CutOff }, ::finish)
                            Page.Cleanup -> CleanupScreen(
                                onDone = { page = Page.Lockdown },
                                // Home, and the page that asks the TV for its yes, belong to the other window.
                                onHome = { startActivity(Intent(this@LockdownActivity, HomeActivity::class.java).addCategory(Intent.CATEGORY_HOME)); finish() },
                                onControl = { HomeActivity.openControl(this@LockdownActivity); finish() },
                            )
                            Page.CutOff -> {
                                val apps by produceState(emptyList<TvApp>()) {
                                    value = withContext(Dispatchers.Default) { loadApps(this@LockdownActivity) }
                                }
                                CutOffScreen(apps, prefs) { page = Page.Lockdown }
                            }
                        } }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumes++
    }

    companion object {
        fun open(context: Context) = context.startActivity(Intent(context, LockdownActivity::class.java))
    }
}
