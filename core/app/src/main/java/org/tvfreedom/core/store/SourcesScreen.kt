package org.tvfreedom.core.store

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.tvfreedom.core.home.TvApp
import org.tvfreedom.core.ui.Glide
import org.tvfreedom.core.ui.PageHeader
import org.tvfreedom.core.ui.Tokens
import org.tvfreedom.core.ui.TvfButton
import org.tvfreedom.core.ui.TvfTextField
import org.tvfreedom.core.ui.fadeEdges
import org.tvfreedom.core.ui.requestWhenReady
import org.tvfreedom.core.ui.style

/** A well-known repository, offered so its long address need not be typed. Fingerprint as published by its makers. */
private const val IZZY = "https://apt.izzysoft.de/fdroid/repo?fingerprint=3BF0D6ABFEAE2F401707B6D966BE743BF0EEE49C2561B9BA39073711F628937A"

/** Type an address, see what is there and who signs it, then say yes or no. */
@Composable
internal fun AddSourcePage(onAdded: (String) -> Unit, onDone: () -> Unit) {
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    val field = remember { FocusRequester() }
    val suggestion = remember { FocusRequester() }
    val suggest = remember { Sources.list.none { it.address == IZZY.substringBefore('?') } }
    val no = remember { FocusRequester() }
    var typed by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    var found by remember { mutableStateOf<Sources.Found?>(null) }

    fun work(block: suspend () -> Unit) {
        if (Sources.busy != null) return
        problem = null
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                problem = (e as? Problem)?.message ?: "Something went wrong"
            }
        }
    }
    fun look(address: String) {
        keyboard?.hide()
        work { found = Sources.look(context, address) }
    }
    BackHandler { if (found != null) found = null else onDone() }

    val f = found
    if (f != null) {
        val s = f.source
        LaunchedEffect(f) { no.requestWhenReady() }
        Question(
            title = "Add ${s.name}?",
            text = "tv-freedom has not checked this source. Add it only if you trust the people behind it.",
            facts = buildList {
                add("Address" to s.address)
                if (s.isRepo) {
                    add("Apps" to "%,d in its list".format(f.count))
                    add("Signed by" to s.holder.ifEmpty { "No name given" })
                    add("Fingerprint" to grouped(s.fingerprint))
                } else {
                    add("Newest release" to f.release)
                }
            },
            note = when {
                f.expected -> "The fingerprint is the one in the address."
                s.isRepo -> "Compare the fingerprint with the one on the source's own page. From now on the TV accepts lists signed with it, and nothing else."
                else -> "You will see who signs the app before it is installed."
            },
            problem = problem,
            yes = Sources.busy ?: "Add this source",
            onYes = {
                work {
                    Sources.add(context, f)
                    onAdded(s.id)
                }
            },
            onNo = { found = null },
            no = no,
        )
        return
    }
    Column(Modifier.fillMaxSize().padding(top = Tokens.Space.SafeY)) {
        PageHeader(
            "Add a source",
            "A place to get apps that tv-freedom does not know. Nothing is added before you say yes.",
            action = "Back", onAction = onDone,
        )
        Column(
            Modifier.fillMaxSize().padding(horizontal = Tokens.Space.SafeX, vertical = Tokens.Space.L),
            verticalArrangement = Arrangement.spacedBy(Tokens.Space.M),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TvfTextField(
                    value = typed, onChange = { typed = it.take(300) }, placeholder = "Address", onDone = { look(typed) },
                    modifier = Modifier.width(560.dp).focusRequester(field), address = true,
                )
                Spacer(Modifier.width(Tokens.Space.M))
                TvfButton(Sources.busy ?: "Look", { look(typed) })
            }
            Text(
                problem ?: "The keyboard of the phone remote types here too.",
                style = Tokens.Type.Callout.style(if (problem != null) Tokens.Colors.Warning else Tokens.Colors.LabelSecondary),
            )
            Column(verticalArrangement = Arrangement.spacedBy(Tokens.Space.Xs)) {
                Text("What works", style = Tokens.Type.Headline.style(Tokens.Colors.LabelSecondary))
                for ((what, example) in listOf(
                    "An F-Droid repository" to "apt.izzysoft.de",
                    "An app on GitHub" to "owner/app",
                    "An app on GitLab or Codeberg" to "codeberg.org/owner/app",
                )) Row {
                    Text(what, style = Tokens.Type.Callout.style(), modifier = Modifier.width(280.dp))
                    Text(example, style = Tokens.Type.Callout.style(Tokens.Colors.LabelSecondary))
                }
            }
            if (suggest) ActionRow(
                "IzzyOnDroid", "A well-known repository with more open-source apps than F-Droid's own", warn = false,
                modifier = Modifier.focusRequester(suggestion),
            ) { look(IZZY) }
        }
    }
    // The field brings up the keyboard, which covers half the page: let it be read first.
    LaunchedEffect(Unit) { (if (suggest) suggestion else field).requestWhenReady() }
}

/** One source: its apps, a check for a newer list, and the way to remove it. */
@Composable
internal fun SourcePage(id: String, installed: Map<String, TvApp>, onPress: (StoreApp) -> Unit, onDone: () -> Unit) {
    BackHandler(onBack = onDone)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    var query by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    var sure by remember { mutableStateOf(false) }
    LaunchedEffect(sure) {
        delay(4000)
        sure = false
    }
    val s = Sources.list.firstOrNull { it.id == id }
    if (s == null) {
        LaunchedEffect(Unit) { onDone() }
        return
    }
    LaunchedEffect(id) {
        first.requestWhenReady()
        // Twice a day at most, and only while the owner is looking at it.
        runCatching { Sources.refresh(context, id, force = false) }.onFailure { if (it is Problem) problem = it.message }
    }
    val all = Sources.apps[id].orEmpty()
    val shown = remember(all, query, s, Sources.pins.size) {
        if (!s.isRepo) listOf(Sources.storeApp(s)) else if (query.isBlank()) all.map { Sources.storeApp(s, it) } else Sources.search(s, query)
    }
    Column(Modifier.fillMaxSize().padding(top = Tokens.Space.SafeY)) {
        PageHeader(
            s.name,
            problem ?: (sourceLine(s) + if (s.isRepo) ". Signed by ${s.holder.ifEmpty { grouped(s.fingerprint).take(19) }}" else "") +
                if (all.any { it.tv } && all.any { !it.tv }) ". The ones made for a TV come first" else "",
            action = "Back", onAction = onDone,
        )
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Tokens.Space.SafeX, vertical = Tokens.Space.M),
            horizontalArrangement = Arrangement.spacedBy(Tokens.Space.S),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (s.isRepo) TvfButton(Sources.busy ?: "Check for changes", {
                if (Sources.busy == null) scope.launch {
                    problem = null
                    runCatching { Sources.refresh(context, id) }.onFailure { if (it !is CancellationException) problem = (it as? Problem)?.message ?: "Something went wrong" }
                }
            })
            TvfButton(if (sure) "Press again to remove it" else "Remove this source", {
                if (sure) scope.launch { Sources.remove(context, id) } else sure = true
            })
            if (sure) Text(
                "Apps you installed from it stay, but get no more updates.",
                style = Tokens.Type.Footnote.style(Tokens.Colors.LabelSecondary),
            ) else if (all.size > 12) TvfTextField(
                value = query, onChange = { query = it.take(40) }, placeholder = "Search", onDone = { scope.launch { first.requestWhenReady() } },
                modifier = Modifier.width(320.dp),
            )
        }
        Glide(pivot = 0.35f) {
            LazyColumn(
                Modifier.fillMaxSize().fadeEdges(top = Tokens.Space.M),
                contentPadding = PaddingValues(start = Tokens.Space.SafeX, end = Tokens.Space.SafeX, top = Tokens.Space.M, bottom = Tokens.Space.Xxl),
                verticalArrangement = Arrangement.spacedBy(Tokens.Space.Xs),
            ) {
                items(shown, key = { it.pkg }) { app ->
                    StoreRow(app, installed[app.pkg], if (app === shown.first()) Modifier.focusRequester(first) else Modifier) { onPress(app) }
                }
                if (shown.isEmpty()) item { Text("No app here runs on this TV", style = Tokens.Type.Callout.style(Tokens.Colors.LabelSecondary)) }
            }
        }
    }
}

/** The one question before an app from an owner's source is installed: is this who you expect? */
@Composable
internal fun AskPage(ask: Installer.Ask) {
    val context = LocalContext.current
    val no = remember { FocusRequester() }
    BackHandler { Installer.answer(context, false) }
    LaunchedEffect(ask) { no.requestWhenReady() }
    Question(
        title = "Install ${ask.name}?",
        text = "It comes from ${ask.source.name}, a source you added. tv-freedom has not checked it.",
        facts = listOf(
            "App" to listOf(ask.pkg, ask.version).filter { it.isNotEmpty() }.joinToString("  "),
            "Size" to "${ask.mb} MB",
            "Signed by" to ask.holder.ifEmpty { "No name given" },
            "Fingerprint" to grouped(ask.cert),
        ),
        note = "From now on this app is only updated by whoever holds this signature. Anyone can write any name in one, so go by the fingerprint.",
        problem = ask.known?.let { "tv-freedom knows this app as $it, signed by someone else. This may not be the real one." },
        yes = "Install",
        onYes = { Installer.answer(context, true) },
        onNo = { Installer.answer(context, false) },
        no = no,
    )
}

/** A question with everything needed to answer it on one screen. The highlight starts on No. */
@Composable
private fun Question(
    title: String,
    text: String,
    facts: List<Pair<String, String>>,
    note: String,
    problem: String?,
    yes: String,
    onYes: () -> Unit,
    onNo: () -> Unit,
    no: FocusRequester,
) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = Tokens.Space.SafeX, vertical = Tokens.Space.SafeY).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(Tokens.Space.M),
    ) {
        Text(title, style = Tokens.Type.LargeTitle.style(), maxLines = 2)
        Text(text, style = Tokens.Type.Title3.style(Tokens.Colors.LabelSecondary))
        Column(verticalArrangement = Arrangement.spacedBy(Tokens.Space.Xs)) {
            for ((what, value) in facts) Row {
                Text(what, style = Tokens.Type.Body.style(Tokens.Colors.LabelSecondary), modifier = Modifier.width(150.dp))
                val print = what == "Fingerprint"
                Text(
                    // Two even lines are easier to compare than one that wraps where it likes.
                    if (print) value.chunked(40).joinToString("\n") { it.trim() } else value,
                    style = Tokens.Type.Body.style().let { if (print) it.copy(fontFamily = FontFamily.Monospace) else it },
                )
            }
        }
        Text(note, style = Tokens.Type.Callout.style(Tokens.Colors.LabelSecondary), modifier = Modifier.width(700.dp))
        if (problem != null) Text(problem, style = Tokens.Type.Headline.style(Tokens.Colors.Warning), modifier = Modifier.width(700.dp))
        Box(Modifier.height(Tokens.Space.Xxs))
        Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.M)) {
            TvfButton("Cancel", onNo, Modifier.focusRequester(no))
            TvfButton(yes, onYes)
        }
    }
}
