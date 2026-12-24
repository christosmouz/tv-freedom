package org.tvfreedom.phone.ui

import org.tvfreedom.phone.AppModel
import org.tvfreedom.phone.tv.FoundTv
import org.tvfreedom.phone.tv.Key
import org.tvfreedom.phone.tv.SavedTv
import org.tvfreedom.phone.tv.TvApp

/** What the screens can ask for. */
interface Actions {
    /** [felt]: the finger has had its tick already, when it came down. */
    fun press(key: Key, felt: Boolean = false) {}
    fun touched() {}
    fun hold(key: Key, each: () -> Unit) {}
    fun release() {}
    fun open(app: TvApp) {}
    fun openKeyboard() {}
    fun type(text: String) {}
    fun enter() {}
    fun closeKeyboard() {}
    fun choose(tv: FoundTv) {}
    fun chooseAddress(typed: String): Boolean = false
    fun submitCode(typed: String) {}
    fun retryPairing() {}
    fun pairAgain() {}
    fun findAnother() {}
    fun use(tv: SavedTv) {}
    fun forget(tv: SavedTv) {}
    fun setVibrate(on: Boolean) {}
    fun sheet(open: Boolean) {}
    fun back() {}
}

class ModelActions(private val model: AppModel) : Actions {
    override fun press(key: Key, felt: Boolean) = model.press(key, felt)
    override fun touched() = model.feel()
    override fun hold(key: Key, each: () -> Unit) = model.hold(key, each)
    override fun release() = model.release()
    override fun open(app: TvApp) = model.open(app)
    override fun openKeyboard() = model.openKeyboard()
    override fun type(text: String) = model.type(text)
    override fun enter() = model.enter()
    override fun closeKeyboard() = model.closeKeyboard()
    override fun choose(tv: FoundTv) = model.choose(tv)
    override fun chooseAddress(typed: String) = model.chooseAddress(typed)
    override fun submitCode(typed: String) = model.submitCode(typed)
    override fun retryPairing() = model.retryPairing()
    override fun pairAgain() = model.pairAgain()
    override fun findAnother() = model.findAnother()
    override fun use(tv: SavedTv) = model.use(tv)
    override fun forget(tv: SavedTv) = model.forget(tv)
    override fun setVibrate(on: Boolean) = model.setVibrate(on)
    override fun sheet(open: Boolean) = model.sheet(open)
    override fun back() { model.back() }
}
