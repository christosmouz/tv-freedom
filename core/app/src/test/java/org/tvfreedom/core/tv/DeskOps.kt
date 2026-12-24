package org.tvfreedom.core.tv

/** The clean-up of a TV made for tests, with the real engine. Made anew over the same TV, it is the app after a restart. */
internal class DeskOps(private val tv: FakeTv) : CleanupOps {
    private fun bloat(pkg: String, category: String, vararg affects: String) = Bloat(pkg, pkg.substringAfterLast('.'), category, "", enabled = tv.power(pkg) == Power.On, affects = affects.toList(), breaks = if (affects.isEmpty()) "" else "It stops")

    val engine = CleanupEngine(tv) { false }.also { tv.engine = it; it.load() }
    override val trial get() = engine.trial
    override val clock24 = true
    override val owing get() = engine.hold != Hold.None || tv.prefs[CleanupEngine.WANT] != null
    override suspend fun connect() = tv.reach(true)
    override fun refused() = false
    override fun allowedBefore() = true
    override suspend fun look(): CleanupPlan {
        val all = listOf(bloat(ADS, "ads"), bloat(REPORTS, "telemetry"))
        val may = listOf(bloat(CAST, "bloat", "cast"))
        return CleanupPlan(all.filter { it.enabled }, (all + may).filter { !it.enabled }, emptyList(), may.filter { it.enabled }, listOf(bloat(UPDATER, "updates")))
    }
    override suspend fun turnOff(plan: CleanupPlan) = engine.turnOff(plan.steps.map { it.pkg }).also { diary.note(it, trial) }
    override suspend fun keep() = engine.keep().also { diary.note(it, trial) }
    override suspend fun putBack(pkgs: List<String>?) = engine.putBack(pkgs).also { diary.note(it, trial) }
    override suspend fun listed() = engine.listed()
    override fun accept(plan: CleanupPlan) = Unit
    override fun off(pkg: String) = tv.power(pkg) == Power.Off
    override val diary = Diary(tv)
    override fun get(key: String) = tv.get(key)
    override fun put(key: String, value: String?) { tv.put(key to value) }
    override fun wall() = tv.wall()

    companion object {
        const val ADS = "com.maker.ads"
        const val REPORTS = "com.maker.reports"
        const val CAST = "com.maker.cast"
        const val UPDATER = "com.maker.update"
        const val VITAL = "com.google.android.tungsten.setupwraith"
        fun tv() = FakeTv(ADS, REPORTS, CAST, UPDATER, VITAL).apply { prefs += mapOf("link_proven" to "1", "link_boot" to "$boot") }
    }
}
