package org.tvfreedom.core.weather

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import android.util.Log
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.tvfreedom.core.data.Prefs
import org.tvfreedom.core.home.rememberNow
import org.tvfreedom.core.ui.DisplayStyle
import org.tvfreedom.core.ui.FocusSurface
import org.tvfreedom.core.ui.PageHeader
import org.tvfreedom.core.ui.Tokens
import org.tvfreedom.core.ui.ease
import org.tvfreedom.core.ui.TvfButton
import org.tvfreedom.core.ui.TvfTextField
import org.tvfreedom.core.ui.pointerInUse
import org.tvfreedom.core.ui.requestWhenReady
import org.tvfreedom.core.ui.style
import java.text.SimpleDateFormat
import java.util.Locale

private val Swap = fadeIn(ease(Tokens.Motion.StandardMs)) togetherWith fadeOut(ease(Tokens.Motion.FastMs))

/** The weather for the owner's town, and the place to pick that town. */
@Composable
fun WeatherScreen(prefs: Prefs, onDone: () -> Unit) {
    var picking by remember { mutableStateOf(prefs.weatherPlace == null) }
    // Back from the town list returns to the weather, if there is any to return to.
    BackHandler { if (picking && prefs.weatherPlace != null) picking = false else onDone() }
    val place = prefs.weatherPlace

    Column(Modifier.fillMaxSize().padding(top = Tokens.Space.SafeY, bottom = Tokens.Space.SafeY)) {
        PageHeader(
            title = "Weather",
            detail = if (picking || place == null) {
                "Pick your town. Only the town is sent, to open-meteo.com."
            } else {
                listOf(place.name, place.region).filter { it.isNotBlank() }.joinToString(", ")
            },
            action = "Done",
            onAction = onDone,
        )
        AnimatedContent(picking, transitionSpec = { Swap }, label = "weather", modifier = Modifier.weight(1f)) { pick ->
            if (pick) {
                TownPicker(
                    onPick = {
                        prefs.updateWeatherPlace(it)
                        Weather.refresh(prefs, force = true)
                        picking = false
                    },
                )
            } else {
                ReportView(
                    prefs = prefs,
                    onChange = { picking = true },
                    onOff = {
                        prefs.updateWeatherPlace(null)
                        Weather.refresh(prefs)
                        onDone()
                    },
                )
            }
        }
    }
}

@Composable
private fun ReportView(prefs: Prefs, onChange: () -> Unit, onOff: () -> Unit) {
    val now by rememberNow()
    val report = Weather.shown(now.time)
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        Weather.refresh(prefs)
        first.requestWhenReady()
    }
    Column(Modifier.fillMaxSize().padding(horizontal = Tokens.Space.SafeX)) {
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.CenterStart) {
            AnimatedContent(report, transitionSpec = { Swap }, label = "report") { r ->
                if (r == null) {
                    Text(
                        if (Weather.failed) "The weather service did not answer. It will be tried again." else "Getting the weather",
                        style = Tokens.Type.Title3.style(Tokens.Colors.LabelSecondary),
                    )
                } else {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        WeatherGlyph(r.code, r.isDay, 132.dp)
                        Spacer(Modifier.width(Tokens.Space.L))
                        Column {
                            Text(degrees(r.temp, prefs.fahrenheit), style = DisplayStyle, maxLines = 1, softWrap = false)
                            Text(describe(r.code), style = Tokens.Type.Title3.style())
                            r.days.firstOrNull()?.let { today ->
                                Text(
                                    "High ${degrees(today.high, prefs.fahrenheit)}   Low ${degrees(today.low, prefs.fahrenheit)}",
                                    style = Tokens.Type.Callout.style(Tokens.Colors.LabelSecondary),
                                )
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.S)) {
                            r.days.drop(1).take(3).forEach { DayCard(it, prefs.fahrenheit) }
                        }
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tokens.Space.S)) {
            TvfButton("Change town", onChange, Modifier.focusRequester(first))
            TvfButton(if (prefs.fahrenheit) "Use °C" else "Use °F", { prefs.updateFahrenheit(!prefs.fahrenheit) })
            TvfButton("Turn off", onOff)
            Spacer(Modifier.weight(1f))
            // The forecast is theirs, under CC BY 4.0, which asks for this line.
            Text("Weather data by Open-Meteo.com", style = Tokens.Type.Caption.style(Tokens.Colors.LabelTertiary))
        }
    }
}

@Composable
private fun DayCard(day: Day, fahrenheit: Boolean) {
    val shape = RoundedCornerShape(Tokens.Radius.Card)
    Column(
        Modifier
            .width(116.dp)
            .clip(shape)
            .background(Tokens.Colors.Glass)
            .border(1.dp, Tokens.Colors.GlassStroke, shape)
            .padding(vertical = Tokens.Space.M),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            SimpleDateFormat("EEEE", Locale.getDefault()).format(day.date),
            style = Tokens.Type.Callout.style(Tokens.Colors.LabelSecondary),
            maxLines = 1,
        )
        Spacer(Modifier.height(Tokens.Space.Xs))
        WeatherGlyph(day.code, isDay = true, size = 44.dp)
        Spacer(Modifier.height(Tokens.Space.Xs))
        Text(degrees(day.high, fahrenheit), style = Tokens.Type.Title3.style())
        Text(degrees(day.low, fahrenheit), style = Tokens.Type.Callout.style(Tokens.Colors.LabelTertiary))
    }
}

/** Type a town, pick it from the matches. Starts from the city the TV's time zone is named after. */
@Composable
private fun TownPicker(onPick: (Place) -> Unit) {
    val guess = remember { Weather.zoneCity() }
    var query by remember { mutableStateOf(guess) }
    // Null until the first search has come back.
    var results by remember { mutableStateOf<List<Place>?>(null) }
    var failed by remember { mutableStateOf(false) }
    val field = remember { FocusRequester() }
    val firstResult = remember { FocusRequester() }
    var placed by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(query) {
        val q = query.trim()
        if (q.length < 2) {
            results = null
            return@LaunchedEffect
        }
        if (results != null) delay(500) // let the typing settle
        try {
            results = Weather.search(q)
            failed = false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("tvf-weather", "town search failed: ${e.message}")
            failed = true
            results = emptyList()
        }
    }
    // The highlight starts on the best match, or on the field when there is nothing to offer.
    // With a mouse the field waits to be clicked, so the keyboard does not cover the page unasked.
    val pointer = pointerInUse()
    LaunchedEffect(results) {
        if (placed) return@LaunchedEffect
        val r = results
        when {
            guess.isEmpty() || (r != null && r.isEmpty()) -> { placed = true; if (!pointer) field.requestWhenReady() }
            r != null -> { placed = true; firstResult.requestWhenReady() }
        }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = Tokens.Space.SafeX)) {
        Spacer(Modifier.height(Tokens.Space.L))
        TvfTextField(
            value = query,
            onChange = { query = it.take(40) },
            placeholder = "Town or city",
            // The keyboard's search key puts the keyboard away and moves to the matches.
            onDone = {
                keyboard?.hide()
                if (results?.isNotEmpty() == true) scope.launch { firstResult.requestWhenReady() }
            },
            // Until the first matches are in, the field stays out of the way, so the keyboard does not jump up.
            modifier = Modifier.focusRequester(field).focusProperties { canFocus = placed },
            action = ImeAction.Search,
        )
        Spacer(Modifier.height(Tokens.Space.M))
        AnimatedContent(results to failed, transitionSpec = { Swap }, label = "towns") { (found, down) ->
            when {
                down -> Note("The town search did not answer. Check the TV's connection.")
                found == null -> Note(if (query.trim().length < 2) "" else "Searching")
                found.isEmpty() -> Note("No town with that name.")
                else -> Column(Modifier.width(420.dp), verticalArrangement = Arrangement.spacedBy(Tokens.Space.Xs)) {
                    found.forEachIndexed { i, place ->
                        TownRow(place, if (i == 0) Modifier.focusRequester(firstResult) else Modifier) { onPick(place) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Note(text: String) {
    Text(text, style = Tokens.Type.Callout.style(Tokens.Colors.LabelSecondary))
}

@Composable
private fun TownRow(place: Place, modifier: Modifier, onClick: () -> Unit) {
    FocusSurface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().height(56.dp),
        shape = RoundedCornerShape(Tokens.Radius.Button),
        color = Tokens.Colors.FillSubtle,
        activeColor = Tokens.Colors.Label,
        activeScale = 1.03f,
        ring = false,
    ) { active ->
        Column(
            Modifier.fillMaxSize().padding(horizontal = Tokens.Space.L),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                place.name,
                style = Tokens.Type.Headline.style(if (active) Tokens.Colors.Bg else Tokens.Colors.Label),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (place.region.isNotBlank()) {
                Text(
                    place.region,
                    style = Tokens.Type.Footnote.style(if (active) Tokens.Colors.Bg.copy(alpha = 0.62f) else Tokens.Colors.LabelSecondary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
