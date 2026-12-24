package org.tvfreedom.core.tv

import java.io.File
import java.nio.file.Files

/**
 * A TV to try the clean-up on. Commands run for real, under this computer's
 * own shell, with stand-ins for `pm`, `cmd` and `kill` and with the TV's
 * folders moved to a temporary one. The link can drop at any command, the TV
 * can lie, restart and change its clock, and time passes only when told to.
 */
internal class FakeTv(vararg packages: String) : Tv {
    val root: File = Files.createTempDirectory("tvf").toFile().apply { deleteOnExit() }
    private val bin = File(root, "bin")
    val files = File(root, "tmp")
    private val proc = File(root, "proc")

    override val me = "org.tvfreedom.core"
    override var sdk = 31
    override var linked = true
    override var quiet = true
    override var debuggingOff = false
    override var homeWorks = true
    var home: String? = me

    /** Hears how the TV answered, as it does from the real link. */
    var engine: CleanupEngine? = null

    /** The TV forgets after every restart whom it let in, and asks. */
    var forgetful = false

    /** Whether somebody is there to say yes. */
    var answers = true
    private var letIn = 7

    /** Whether the TV can be reached at all. */
    var up = true
    var elapsed = 1_000_000L
    var boot = 7
    var wall = 1_700_000_000_000L

    val prefs = HashMap<String, String>()
    var saves = true

    /** Cuts the link at that command from now on, counted from 1. [late]: the TV still does it, but the answer is lost. */
    var dropAt = 0
    var late = false
    private var count = 0
    val log = ArrayList<String>()

    /** Commands the TV says yes to without doing them. */
    var lies: (String) -> Boolean = { false }

    /** Whether a process started in the background stays. */
    var keepsProcesses = true

    private class Job(val pid: Int, val script: String, val at: Long)
    private val jobs = ArrayList<Job>()
    private var pids = 4_000_000 // far above any number this computer uses

    init {
        for (d in listOf(bin, files, proc, dir("pkg"), dir("off"), dir("bornOff"), dir("refuseOff"), dir("refuseOn"), dir("at"))) d.mkdirs()
        for (p in packages.toList() + me + "com.android.shell") File(dir("pkg"), p).createNewFile()
        stub(
            "pm",
            """
            echo "${'$'}(cat ${'$'}R/clock 2>/dev/null) ${'$'}*" >> ${'$'}R/pm.log
            case "${'$'}1" in
            default-state) if [ ! -e ${'$'}R/refuseOn/${'$'}2 ]; then rm -f ${'$'}R/off/${'$'}2; [ -e ${'$'}R/bornOff/${'$'}2 ] && : > ${'$'}R/off/${'$'}2; fi;;
            enable) [ -e ${'$'}R/refuseOn/${'$'}2 ] || rm -f ${'$'}R/off/${'$'}2;;
            disable-user) [ -e ${'$'}R/refuseOff/${'$'}4 ] && { echo "Cannot disable a protected package"; exit 255; }; : > ${'$'}R/off/${'$'}4;;
            list) shift 2; want=; like=
              while [ ${'$'}# -gt 0 ]; do case "${'$'}1" in --user) shift;; -d|-e) want=${'$'}1;; *) like=${'$'}1;; esac; shift; done
              for f in ${'$'}R/pkg/*; do p=${'$'}{f##*/}
                case "${'$'}p" in *"${'$'}like"*) ;; *) continue;; esac
                [ "${'$'}want" = -d ] && [ ! -e ${'$'}R/off/${'$'}p ] && continue
                [ "${'$'}want" = -e ] && [ -e ${'$'}R/off/${'$'}p ] && continue
                echo "package:${'$'}p"
              done;;
            esac
            exit 0
            """,
        )
        stub("cmd", "[ -e ${'$'}R/silent ] && { echo \"cmd: Can't find service: package\"; exit 20; }\nif [ \"${'$'}1\" = settings ]; then case ${'$'}2 in get) cat ${'$'}R/set-${'$'}4 2>/dev/null || echo null;; delete) rm -f ${'$'}R/set-${'$'}4;; esac; exit 0; fi\nshift; exec pm \"${'$'}@\"")
        // Which app is in front, as Android writes it. Nothing at all reads as null.
        stub("dumpsys", "echo \"  mFocusedApp=$(cat ${'$'}R/front 2>/dev/null || echo null)\"")
        stub(
            "am",
            """
            echo "${'$'}*" >> ${'$'}R/am.log
            for p; do :; done
            if [ -e ${'$'}R/pkg/${'$'}p ] && [ ! -e ${'$'}R/off/${'$'}p ]; then echo "ActivityRecord{2 u0 ${'$'}p/.Home t6}" > ${'$'}R/front; echo Starting; else echo "Error: Activity not started"; fi
            """,
        )
        File(root, "front").writeText("ActivityRecord{1 u0 $me/.home.HomeActivity t5}\n")
        stub("tvkill", "rm -rf ${'$'}R/proc/${'$'}1")
        stub("tvpkill", "exit 0")
        // Moves the clock on, and does what is due by then. Ends the script that waits once [limit] is reached.
        stub(
            "sleep",
            """
            was=${'$'}(cat ${'$'}R/clock); now=${'$'}((was + ${'$'}1)); echo ${'$'}now > ${'$'}R/clock
            for f in ${'$'}R/at/*; do [ -e "${'$'}f" ] || continue; t=${'$'}{f##*/}; t=${'$'}{t%%-*}
              if [ ${'$'}t -gt ${'$'}was ] && [ ${'$'}t -le ${'$'}now ]; then . "${'$'}f"; fi; done
            [ ${'$'}now -lt ${'$'}(cat ${'$'}R/limit) ]
            """,
        )
    }

    /** The page of an app that is in front. Null when there is none. */
    var front: String?
        get() = File(root, "front").takeIf { it.exists() }?.readText()?.substringAfter(" u0 ")?.substringBefore(" t")
        set(value) { File(root, "front").run { if (value == null) delete() else writeText("ActivityRecord{1 u0 $value t5}\n") } }

    /** The home screens that were opened, in order. */
    fun opened(): List<String> = File(root, "am.log").takeIf { it.exists() }?.readLines().orEmpty().map { it.substringAfterLast(' ') }

    fun dir(name: String) = File(root, name)
    private fun stub(name: String, text: String) = File(bin, name).apply {
        writeText("#!/bin/sh\nR=$root\n" + text.trimIndent().replace("${'$'}R", root.path) + "\n")
        setExecutable(true)
    }

    /** The TV's folders and its `kill` are not this computer's. */
    fun here(script: String) = script.replace("/data/local/tmp", files.path).replace("/proc/", proc.path + "/")
        .replace("pkill ", "tvpkill ").replace(Regex("(?<![a-z])kill "), "tvkill ")

    fun sh(script: String, shell: String = "sh"): TvShell.Out {
        val p = ProcessBuilder(shell, "-c", here(script)).redirectErrorStream(true).apply { environment()["PATH"] = "$bin:/usr/bin:/bin" }.start()
        val text = p.inputStream.bufferedReader().readText().trim()
        return TvShell.Out(text.replace(files.path, "/data/local/tmp"), p.waitFor() == 0)
    }

    private fun perform(command: String): TvShell.Out {
        if (lies(command)) return TvShell.Out("", true)
        if (!command.startsWith("nohup sh -c '")) return sh(command)
        val script = command.removePrefix("nohup sh -c '").substringBefore("' >/dev/null")
        val pid = ++pids
        if (keepsProcesses) {
            File(proc, "$pid").mkdirs()
            File(proc, "$pid/cmdline").writeText("sh\u0000-c\u0000$script")
            val wait = Regex("^sleep (\\d+); ").find(script)
            if (wait != null) jobs += Job(pid, script.substring(wait.value.length), elapsed + wait.groupValues[1].toLong() * 1000)
        }
        return TvShell.Out("$pid", true)
    }

    override suspend fun run(command: String): TvShell.Out {
        if (!linked) return TvShell.Out("not connected", false)
        count++
        log += command
        if (!up || dropAt == count) {
            if (up && late) perform(command)
            up = false
            linked = false
            return TvShell.Out("lost", false)
        }
        return perform(command)
    }

    /** Counts commands from here on. */
    fun cutAt(step: Int, late: Boolean) {
        count = 0
        dropAt = step
        this.late = late
    }

    override suspend fun reach(ask: Boolean): Boolean {
        if (!up) linked = false
        else if (!linked && (quiet || ask)) {
            val asks = forgetful && letIn != boot
            quiet = !asks
            linked = !asks || answers
            if (linked) letIn = boot
            engine?.answered(asks, linked)
            if (linked) engine?.relinked()
        }
        return linked
    }

    override fun power(pkg: String) = when {
        !File(dir("pkg"), pkg).exists() -> Power.Gone
        File(dir("off"), pkg).exists() -> Power.Off
        else -> Power.On
    }

    override fun home() = home
    override fun clock() = Clock(elapsed, boot)
    override fun wall() = wall
    override suspend fun pause(ms: Long) = pass(ms)

    /** Whether the app may write Android's settings. */
    var maySignal = true
    val call get() = File(root, "set-${HomeGuard.CALL}")
    override fun signal(id: String?): Boolean {
        if (maySignal) if (id == null) call.delete() else call.writeText("$id\n")
        return maySignal
    }

    /** The guards that would act. One that is not named in the file ends at its next look. */
    fun acting(): List<String> {
        val id = File(files, "tvf-guard").takeIf { it.exists() }?.readText()?.trim() ?: return emptyList()
        return proc.listFiles().orEmpty().map { File(it, "cmdline").readText() }.filter { "id=$id;" in it }
    }

    fun uninstall() = File(dir("pkg"), me).delete()

    /** Lets the guard the engine started run for [seconds], if there is one. */
    fun guardRuns(seconds: Int) {
        val it = acting().singleOrNull() ?: return
        File(root, "clock").writeText("0")
        File(root, "limit").writeText("${seconds + 1}")
        sh(it.substringAfter("-c\u0000"), if (File("/bin/dash").exists()) "/bin/dash" else "sh")
        elapsed += seconds * 1000L
    }
    override fun get(key: String) = prefs[key]
    override fun put(vararg values: Pair<String, String?>): Boolean {
        if (saves) for ((k, v) in values) if (v == null) prefs -= k else prefs[k] = v
        return saves
    }

    /** Time goes by, and timers that are due do their work. */
    fun pass(ms: Long) {
        elapsed += ms
        wall += ms
        for (j in jobs.filter { it.at <= elapsed }) {
            jobs -= j
            if (File(proc, "${j.pid}").exists()) sh(j.script)
            File(proc, "${j.pid}").deleteRecursively()
        }
    }

    /** What switching debugging off does to everything started over it. */
    fun endProcesses() {
        jobs.clear()
        proc.listFiles()?.forEach { it.deleteRecursively() }
        linked = false
    }

    fun restart() {
        endProcesses()
        boot++
        elapsed = 60_000
    }

    fun process(pid: Int, text: String) = File(proc, "$pid").run { mkdirs(); File(this, "cmdline").writeText(text) }
    fun processes(text: String) = proc.listFiles().orEmpty().count { File(it, "cmdline").readText().contains(text) }
    fun mark(dir: String, vararg pkgs: String) = pkgs.forEach { File(dir(dir), it).createNewFile() }
    fun off(): Set<String> = dir("off").list().orEmpty().toSet()
    fun list(): List<String> = File(files, "tvf-disabled").takeIf { it.exists() }?.readText().orEmpty().lines().filter { it.isNotBlank() }

    /** Trials the TV has a file for. */
    fun trials(): List<String> = files.list().orEmpty().filter { it.startsWith("tvf-trial") }

    /** Puts the computer tool's trial on the TV, with its timer running. */
    fun computerTrial(id: String, vararg pkgs: String) {
        mark("off", *pkgs)
        File(files, "tvf-disabled").appendText(pkgs.joinToString("") { "$it\n" })
        File(files, "tvf-trial-$id").writeText(pkgs.joinToString(" ") + "\n")
        File(files, "tvf-trial").writeText("$id\n")
        process(77, "sh -c sleep 600; [ -f tvf-trial-$id ]")
    }
}
