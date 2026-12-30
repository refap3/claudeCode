package uk.deprec.collatz421

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.filter
import java.math.BigInteger
import kotlin.math.roundToInt

/** Start numbers with a surprisingly long way down, and their step counts. */
val FAMOUS = listOf(27L to 111, 97L to 118, 871L to 178, 6171L to 261, 77031L to 350, 837799L to 524, 63728127L to 949)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Screen(m: CollatzModel) {
    var showHistory by rememberSaveable { mutableStateOf(false) }

    // Frames stop while the app is in the background, so the animation pauses by itself.
    LaunchedEffect(m.playing) {
        var last = withFrameNanos { it }
        while (m.playing) {
            val now = withFrameNanos { it }
            m.advance(((now - last) / 1e9f).coerceAtMost(0.1f))
            last = now
        }
    }
    val view = LocalView.current
    DisposableEffect(m.playing) {
        view.keepScreenOn = m.playing
        onDispose { view.keepScreenOn = false }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("421") },
                actions = {
                    IconButton(onClick = { showHistory = true }) { Icon(Icons.Default.History, "History") }
                },
            )
        },
    ) { insets ->
        BoxWithConstraints(Modifier.padding(insets).consumeWindowInsets(insets).fillMaxSize()) {
            if (maxWidth > maxHeight) {
                Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Column(
                        Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        // Little height here: the running number and its controls come first.
                        m.run?.let { Playback(m, it) }
                        Entry(m)
                    }
                    Details(m, Modifier.weight(1f).fillMaxHeight())
                }
            } else {
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Entry(m)
                    m.run?.let { Playback(m, it) }
                    Details(m, Modifier.weight(1f).fillMaxWidth())
                }
            }
        }
    }
    if (showHistory) HistorySheet(m) { showHistory = false }
}

@Composable
private fun Entry(m: CollatzModel) {
    // Hide the keyboard but keep the focus: clearing it hands a physical Enter key to the History button.
    val keyboard = LocalSoftwareKeyboardController.current
    val go = { if (m.go()) keyboard?.hide() }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedTextField(
            value = m.input,
            onValueChange = m::type,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Any positive whole number") },
            singleLine = true,
            isError = m.error != null,
            supportingText = m.error?.let { { Text(it) } },
            trailingIcon = {
                if (m.input.isNotEmpty()) {
                    IconButton(onClick = { m.type("") }) { Icon(Icons.Default.Clear, "Clear") }
                }
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { go() }),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { go() }, modifier = Modifier.weight(1f)) { Text("Run") }
            FilledTonalButton(onClick = { keyboard?.hide(); m.random() }, modifier = Modifier.weight(1f)) {
                Icon(Icons.Default.Casino, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Random")
            }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(FAMOUS) { (n, steps) ->
                SuggestionChip(
                    onClick = { keyboard?.hide(); m.pick(BigInteger.valueOf(n)) },
                    label = { Text("${group(n.toString())} · $steps steps") },
                )
            }
        }
    }
}

@Composable
private fun Playback(m: CollatzModel, run: Run) {
    val step = m.step
    val done = m.finished
    val peakStep = run.peakStep(step)
    val peak = remember(run, peakStep) { pretty(run.valueAt(peakStep)) }
    // Sized by the run's highest value, so the text does not jump while playing.
    val longest = remember(run) { pretty(run.valueAt(run.peakStep(run.steps))).length }
    val odd = run.oddSteps(step)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Card(
            Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = if (done) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceContainerHigh,
            ),
        ) {
            Column(Modifier.fillMaxWidth().padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    pretty(run.valueAt(step)),
                    fontSize = if (longest <= 11) 48.sp else if (longest <= 18) 32.sp else 20.sp,
                    lineHeight = 56.sp,
                    fontWeight = FontWeight.Medium,
                    style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (done) "Reached 1 after ${group(run.steps.toString())} steps"
                    else "Step ${group(step.toString())} of ${group(run.steps.toString())}",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Stat("Highest", peak, Modifier.weight(2f))
            Stat("÷ 2", group((step - odd).toString()), Modifier.weight(1f))
            Stat("× 3 + 1", group(odd.toString()), Modifier.weight(1f))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            FilledIconButton(onClick = m::togglePlay) {
                when {
                    done -> Icon(Icons.Default.Replay, "Replay")
                    m.playing -> Icon(Icons.Default.Pause, "Pause")
                    else -> Icon(Icons.Default.PlayArrow, "Play")
                }
            }
            IconButton(onClick = m::skipToEnd, enabled = !done) { Icon(Icons.Default.SkipNext, "Skip to end") }
            Slider(m.speed, m::changeSpeed, Modifier.weight(1f).padding(horizontal = 8.dp))
            Text(
                "${rate(m.speed).roundToInt()}/s",
                Modifier.width(48.dp),
                textAlign = TextAlign.End,
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Details(m: CollatzModel, modifier: Modifier) {
    val run = m.run
    if (run == null) {
        Box(modifier, contentAlignment = Alignment.Center) {
            if (m.computing) CircularProgressIndicator()
            else Text(
                "Even: divide by 2.\nOdd: multiply by 3 and add 1.\nRepeat, and see where it ends.",
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Column(modifier) {
        TabRow(tab, containerColor = MaterialTheme.colorScheme.surface) {
            Tab(tab == 0, { tab = 0 }, text = { Text("Graph") })
            Tab(tab == 1, { tab = 1 }, text = { Text("Steps") })
        }
        if (tab == 0) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Top line: " + remember(run) { pretty(run.valueAt(run.peakStep(run.steps))) },
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FilterChip(m.logScale, { m.changeScale(!m.logScale) }, { Text("Log scale") })
            }
            Graph(run, m.step, m.logScale, Modifier.weight(1f).fillMaxWidth().padding(bottom = 8.dp))
        } else {
            StepList(run, m.step, Modifier.weight(1f).fillMaxWidth())
        }
    }
}

/** Follows the newest step until dragged away; scrolling back to the bottom resumes following. */
@Composable
private fun StepList(run: Run, step: Int, modifier: Modifier) {
    val list = rememberLazyListState()
    var follow by remember(run) { mutableStateOf(true) }
    LaunchedEffect(list, run) {
        list.interactionSource.interactions.collect { if (it is DragInteraction.Start) follow = false }
    }
    LaunchedEffect(list, run) {
        snapshotFlow { !list.isScrollInProgress && !list.canScrollForward }.filter { it }.collect { follow = true }
    }
    LaunchedEffect(run, step, follow) { if (follow) list.scrollToItem(step) }

    LazyColumn(modifier, state = list) {
        items(step + 1) { i ->
            val odd = run.cameFromOdd(i)
            val color = when {
                i == 0 -> MaterialTheme.colorScheme.onSurfaceVariant
                odd -> MaterialTheme.colorScheme.tertiary
                else -> MaterialTheme.colorScheme.primary
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    group(i.toString()),
                    Modifier.width(64.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(if (i == 0) "start" else if (odd) "× 3 + 1" else "÷ 2", Modifier.width(72.dp), color = color)
                Text(
                    remember(run, i) { pretty(run.valueAt(i)) },
                    Modifier.weight(1f),
                    textAlign = TextAlign.End,
                    color = color,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HistorySheet(m: CollatzModel, close: () -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = close) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("History", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            if (m.history.isNotEmpty()) TextButton(onClick = { confirm = true }) { Text("Clear") }
        }
        if (m.history.isEmpty()) Text("No finished runs yet.", Modifier.padding(16.dp))
        LazyColumn {
            items(m.history) { past ->
                ListItem(
                    headlineContent = { Text(remember(past) { pretty(past.start) }) },
                    supportingContent = { Text("${group(past.steps.toString())} steps · highest ${past.peak}") },
                    colors = ListItemDefaults.colors(containerColor = BottomSheetDefaults.ContainerColor),
                    modifier = Modifier.clickable { m.pick(past.start); close() },
                )
            }
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Clear history?") },
        text = { Text("This removes all ${m.history.size} saved runs.") },
        confirmButton = { TextButton(onClick = { m.clearHistory(); confirm = false }) { Text("Clear") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } },
    )
}
