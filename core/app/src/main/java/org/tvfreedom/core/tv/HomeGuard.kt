package org.tvfreedom.core.tv

/**
 * Brings back everything tv-freedom turned off when tv-freedom is uninstalled.
 *
 * An app gets no chance to do anything when it is removed, so this runs
 * outside it: a small loop on the TV, started over the debugging link like the
 * timer of a trial. It runs while anything is on the TV's list. Every 20
 * seconds, or every minute while no home screen is off, it asks Android whether
 * tv-freedom is still installed. When it is gone, the loop turns everything on
 * that list back on, home screens first, sees to it that one is on screen,
 * removes what tv-freedom left in the TV's folder, gives the screensaver back
 * to the TV, and ends.
 *
 * Asking costs two short-lived processes each time. Android gives the shell
 * nothing cheaper that holds on versions 8 to 14: the app's file can stay
 * after an uninstall (another profile still has it) and moves with every
 * update, and watching the file needs a right the shell is not sure to have.
 * It holds no wake lock, and `sleep` stands still while the TV sleeps.
 *
 * An app that stops at every start cannot reach the TV over the link, where
 * Android may ask a question nobody gets to see. It can still write one
 * setting. When that holds the id of this very guard, the guard turns the home
 * screens on, and only those, and opens one: Android would keep starting the app
 * that stops. It answers once, and goes on looking for an uninstall. An id is
 * used once, so an old call never counts.
 *
 * It ends with the debugging service: when the TV restarts, or debugging is
 * switched off. [CleanupEngine] starts it again as soon as the link is back.
 */
internal object HomeGuard {
    const val FILE = "/data/local/tmp/tvf-guard"

    /** Starts every id, so a trial's timer is never taken for a guard. A new number replaces guards of older versions. */
    const val PREFIX = "g4"

    /** The setting that calls the guard, among Android's global ones. */
    const val CALL = "tvf_home_back"

    /** Still names our screensaver after an uninstall. Without it the TV goes back to the one it came with. */
    private const val SAVER = "screensaver_components"

    private const val EVERY_S = 20

    /** With the TV's home screen on, an uninstall leaves nobody in the dark. */
    private const val CALM_S = 60

    /** How an id starts for a guard that brings [homes] back, and for one that has none to bring back. */
    fun prefix(homes: List<String>) = PREFIX + if (homes.isEmpty()) "b" else "a"

    /**
     * An update can make the app look missing for a moment. Gone means missing three times over 15 seconds, the last
     * time right before acting, and only while Android does answer for a package every TV has.
     */
    private const val AGAIN_S = 10
    private const val LAST_S = 5

    /** What does not come back in this many rounds never will. It stays on the list. */
    private const val ROUNDS = 30

    /** Holds no single quote: it is handed to `sh -c '...'`. [homes] go first, and go even when the list is lost. Nothing else is ever turned on that is not on the list. */
    fun script(id: String, app: String, homes: List<String>): String = """
        set -f; id=$id; g=$FILE; l=${CleanupEngine.LIST}; c=;
        has() { for x in ${'$'}(cmd package list packages --user 0 ${'$'}2 ${'$'}1 2>/dev/null); do [ "${'$'}x" = "package:${'$'}1" ] && return 0; done; return 1; };
        here() { has $app && return 0; has com.android.shell && return 1; return 0; };
        mine() { [ "${'$'}(cat ${'$'}g 2>/dev/null)" = "${'$'}id" ]; };
        called() { [ "${'$'}(cmd settings get global $CALL 2>/dev/null)" = "${'$'}id" ]; };
        while sleep ${if (homes.isEmpty()) CALM_S else EVERY_S}; do
        mine || exit 0;
        if [ -z "${'$'}c" ] && called; then
        left=;
        for p in ${homes.joinToString(" ")}; do
        has ${'$'}p -e && continue;
        ${CleanupEngine.turnOn("\$p")};
        has ${'$'}p -e || left=1;
        done;
        [ -z "${'$'}left" ] && { ${CleanupEngine.toFront(app)}; cmd settings delete global $CALL; c=1; };
        fi;
        here && continue; sleep $AGAIN_S; here && continue; sleep $LAST_S; here && continue;
        n=0;
        while mine; do
        left=;
        for p in ${homes.joinToString(" ")} ${'$'}(cat ${'$'}l 2>/dev/null); do
        has ${'$'}p -e && continue;
        ${CleanupEngine.turnOn("\$p")};
        has ${'$'}p -e || left="${'$'}left ${'$'}p";
        done;
        [ ${'$'}n = 0 ] && { ${CleanupEngine.toFront(app)}; };
        [ -z "${'$'}left" ] && { case "${'$'}(cmd settings get secure $SAVER 2>/dev/null)" in $app/*) cmd settings delete secure $SAVER;; esac; set +f; rm -f ${'$'}l ${'$'}g ${CleanupEngine.LINK} ${CleanupEngine.TRIAL} ${CleanupEngine.TRIAL}-*; exit 0; };
        printf "%s\n" ${'$'}left > ${'$'}l;
        n=${'$'}((n+1)); [ ${'$'}n -ge $ROUNDS ] && { rm -f ${'$'}g; exit 0; };
        sleep $EVERY_S;
        done;
        done
    """.trimIndent().replace('\n', ' ')
}
