package org.tvfreedom.core.photos

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.tvfreedom.core.settings.small
import org.tvfreedom.core.ui.FocusSurface
import org.tvfreedom.core.ui.ListRow
import org.tvfreedom.core.ui.PageHeader
import org.tvfreedom.core.ui.Tokens
import org.tvfreedom.core.ui.TvfButton
import org.tvfreedom.core.ui.TvfIcon
import org.tvfreedom.core.ui.TvfTextField
import org.tvfreedom.core.ui.fadeEdges
import org.tvfreedom.core.ui.requestWhenReady
import org.tvfreedom.core.ui.style
import java.io.File

private enum class Part { Overview, Connect, Albums, Kept }

/** Where the photos of the screensaver come from: the owner's Immich server, and photos kept from a phone. */
@Composable
internal fun PhotosScreen(onDone: () -> Unit) {
    var part by remember { mutableStateOf(Part.Overview) }
    val back = { if (part == Part.Overview) onDone() else part = Part.Overview }
    BackHandler(onBack = back)
    Column(Modifier.fillMaxSize().padding(top = Tokens.Space.SafeY)) {
        PageHeader(
            title = when (part) {
                Part.Overview -> "Your photos"
                Part.Connect -> "Immich"
                Part.Albums -> "Albums"
                Part.Kept -> "From your phone"
            },
            detail = when (part) {
                Part.Overview -> "The TV only looks at your photos. It never changes them."
                Part.Connect -> "Make a key in Immich under Account settings, API keys, with asset.read, asset.view and album.read."
                Part.Albums -> "Photos come from every album you choose."
                Part.Kept -> "Press a photo twice to remove it from the TV."
            },
            action = "Done",
            onAction = back,
        )
        when (part) {
            Part.Overview -> Overview { part = it }
            Part.Connect -> Connect { part = Part.Overview }
            Part.Albums -> Albums()
            Part.Kept -> KeptGrid { part = Part.Overview }
        }
    }
}

@Composable
private fun Overview(open: (Part) -> Unit) {
    val context = LocalContext.current
    val first = remember { FocusRequester() }
    val ready = remember { Immich.ready(context) }
    var pick by remember { mutableStateOf(Immich.pick(context)) }
    val kept = remember { KeptPhotos.all(context).size }
    LaunchedEffect(Unit) { first.requestWhenReady() }
    fun choose(next: Pick) {
        pick = next
        Immich.choose(context, next, Immich.albums(context))
    }
    Column(Modifier.padding(horizontal = Tokens.Space.SafeX, vertical = Tokens.Space.L), verticalArrangement = Arrangement.spacedBy(Tokens.Space.Xs)) {
        ListRow("Immich server", if (ready) Immich.address(context) else "", if (ready) "Connected" else "Not connected", Modifier.focusRequester(first)) { open(Part.Connect) }
        if (ready) {
            ListRow("Show everything", "", if (pick == Pick.All) "On" else "") { choose(Pick.All) }
            ListRow("Show favorites", "", if (pick == Pick.Favorites) "On" else "") { choose(Pick.Favorites) }
            val n = Immich.albums(context).size
            ListRow("Show albums", "", if (pick != Pick.Albums) "" else if (n == 1) "1 album" else "$n albums") { open(Part.Albums) }
        }
        ListRow(
            "From your phone", if (kept == 0) "Send a photo with the phone remote, then choose Keep for the screensaver on the TV" else "",
            when (kept) { 0 -> "None"; 1 -> "1 photo"; else -> "$kept photos" },
        ) { if (kept > 0) open(Part.Kept) }
    }
}

@Composable
private fun Connect(onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    var address by remember { mutableStateOf(Immich.address(context)) }
    var key by remember { mutableStateOf("") }
    var says by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    val field = remember { FocusRequester() }
    val keyField = remember { FocusRequester() }
    val button = remember { FocusRequester() }
    LaunchedEffect(Unit) { field.requestWhenReady() }

    fun connect() {
        if (job?.isActive == true) return
        keyboard?.hide()
        wrong = false
        says = "Trying"
        job = scope.launch {
            try {
                val typed = key.trim()
                val c = withContext(Dispatchers.IO) { ImmichServer.connect(address, typed) }
                Immich.set(context, c.address, typed)
                if (c.empty) says = "Connected. There are no photos in Immich yet" else onClose()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                wrong = true
                // Every message these throw is written for the owner. Anything else is not.
                says = if (e is java.io.IOException) e.message.orEmpty() else "That did not work. Check the address and the key"
            }
        }
    }
    Row(Modifier.padding(horizontal = Tokens.Space.SafeX, vertical = Tokens.Space.L), horizontalArrangement = Arrangement.spacedBy(Tokens.Space.Xl)) {
        Column {
            TvfTextField(address, { address = it.take(200) }, "Address, like 192.168.1.20", onDone = { scope.launch { keyField.requestWhenReady() } }, Modifier.focusRequester(field), address = true)
            Spacer(Modifier.height(Tokens.Space.S))
            TvfTextField(key, { key = it.take(200) }, "API key", onDone = {
                scope.launch { button.requestWhenReady() }
                connect()
            }, Modifier.focusRequester(keyField), secret = true)
            Spacer(Modifier.height(Tokens.Space.M))
            Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.S)) {
                TvfButton("Connect", ::connect, Modifier.focusRequester(button))
                if (Immich.ready(context)) TvfButton("Disconnect", {
                    job?.cancel()
                    Immich.clear(context)
                    onClose()
                })
            }
        }
        // Beside the boxes, where the TV's keyboard does not cover it.
        Text(
            says.ifEmpty { "The phone remote can type both for you. The key stays on this TV." },
            style = Tokens.Type.Callout.style(if (wrong) Tokens.Colors.Warning else Tokens.Colors.LabelSecondary),
            modifier = Modifier.padding(top = Tokens.Space.M).weight(1f),
        )
    }
}

@Composable
private fun Albums() {
    val context = LocalContext.current
    var chosen by remember { mutableStateOf(Immich.albums(context)) }
    var problem by remember { mutableStateOf("") }
    val first = remember { FocusRequester() }
    val albums by produceState<List<Album>?>(null) {
        value = try {
            withContext(Dispatchers.IO) { Immich.server(context)?.albums() }?.sortedBy { it.name.lowercase() }.orEmpty()
        } catch (e: java.io.IOException) {
            problem = e.message.orEmpty()
            null
        }
    }
    LaunchedEffect(albums) { if (!albums.isNullOrEmpty()) first.requestWhenReady() }
    val list = albums
    if (list.isNullOrEmpty()) {
        Text(
            if (problem.isNotEmpty()) problem else if (list == null) "Getting your albums" else "There are no albums in Immich yet",
            style = Tokens.Type.Callout.style(Tokens.Colors.LabelSecondary),
            modifier = Modifier.padding(horizontal = Tokens.Space.SafeX, vertical = Tokens.Space.L),
        )
        return
    }
    LazyColumn(
        Modifier.fillMaxSize().padding(top = Tokens.Space.S).fadeEdges(top = Tokens.Space.S),
        contentPadding = PaddingValues(start = Tokens.Space.SafeX, end = Tokens.Space.SafeX, top = Tokens.Space.S, bottom = Tokens.Space.Xxl),
        verticalArrangement = Arrangement.spacedBy(Tokens.Space.Xs),
    ) {
        itemsIndexed(list, key = { _, a -> a.id }) { i, album ->
            ListRow(
                album.name.ifBlank { "No name" }, if (album.count == 1) "1 item" else "${album.count} items", if (album.id in chosen) "On" else "Off",
                if (i == 0) Modifier.focusRequester(first) else Modifier,
            ) {
                chosen = if (album.id in chosen) chosen - album.id else chosen + album.id
                Immich.choose(context, if (chosen.isEmpty()) Pick.All else Pick.Albums, chosen)
            }
        }
    }
}

@Composable
private fun KeptGrid(onEmpty: () -> Unit) {
    val context = LocalContext.current
    var files by remember { mutableStateOf(KeptPhotos.all(context)) }
    var asked by remember { mutableStateOf<File?>(null) }
    val first = remember { FocusRequester() }
    LaunchedEffect(files) { if (files.isEmpty()) onEmpty() else first.requestWhenReady() }
    LazyVerticalGrid(
        GridCells.Fixed(5),
        Modifier.fillMaxSize().padding(top = Tokens.Space.S).fadeEdges(top = Tokens.Space.S),
        contentPadding = PaddingValues(horizontal = Tokens.Space.SafeX, vertical = Tokens.Space.M),
        horizontalArrangement = Arrangement.spacedBy(Tokens.Space.M),
        verticalArrangement = Arrangement.spacedBy(Tokens.Space.M),
    ) {
        itemsIndexed(files, key = { _, f -> f.name }) { i, file ->
            val picture by produceState<ImageBitmap?>(null, file) { value = withContext(Dispatchers.IO) { small(file) } }
            FocusSurface(
                onClick = {
                    if (asked == file) {
                        file.delete()
                        files = files - file
                    } else asked = file
                },
                modifier = (if (i == 0) Modifier.focusRequester(first) else Modifier).aspectRatio(16f / 9),
                shape = RoundedCornerShape(Tokens.Radius.Tile),
                activeScale = 1.06f,
                lift = true,
                onActive = { asked = null },
            ) {
                picture?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                if (asked == file) Box(Modifier.align(Alignment.Center)) { TvfIcon(Icons.Rounded.Delete, Color.White, 40.dp) }
            }
        }
    }
}
