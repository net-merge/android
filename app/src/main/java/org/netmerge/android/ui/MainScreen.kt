package org.netmerge.android.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.netmerge.android.Engine
import org.netmerge.android.R
import org.netmerge.android.Stats
import org.netmerge.android.UpdateCheck

@Composable
fun MainScreen(
    phase: Engine.Phase,
    stats: List<Stats>,
    history: Map<String, List<Float>>,
    evenSplit: Boolean,
    onToggle: () -> Unit,
    onEvenSplit: (Boolean) -> Unit,
    useAllNetworks: Boolean,
    onUseAllNetworks: (Boolean) -> Unit,
    autoPause: Boolean,
    onAutoPause: (Boolean) -> Unit,
    startOnBoot: Boolean,
    onStartOnBoot: (Boolean) -> Unit,
    onLimit: (String, Double) -> Unit,
    update: String?,
    version: String,
) {
    val p = LocalPalette.current
    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(p.backgroundTop, p.backgroundBottom))),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Header(phase, stats.size)
            Spacer(Modifier.height(16.dp))
            PowerButton(phase, onToggle, size = 172.dp)
            Spacer(Modifier.height(16.dp))
            CombinedSpeed(phase, stats)
            Spacer(Modifier.height(18.dp))

            AnimatedVisibility(
                visible = phase == Engine.Phase.ON || phase == Engine.Phase.PAUSED,
                enter = fadeIn(tween(500)) + expandVertically(tween(500)),
                exit = fadeOut(tween(300)) + shrinkVertically(tween(300)),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    for ((i, s) in stats.withIndex()) {
                        NetworkCard(s, stats, i, onLimit)
                    }
                    if (stats.isEmpty()) WaitingCard()
                    ChartCard(stats, history)
                }
            }
            AnimatedVisibility(
                visible = phase == Engine.Phase.OFF,
                enter = fadeIn(tween(500)),
                exit = fadeOut(tween(200)),
            ) {
                IntroCard()
            }
            Spacer(Modifier.height(14.dp))
            SupportCard()
            Spacer(Modifier.height(14.dp))
            LimitsCard()
            Spacer(Modifier.height(14.dp))
            SettingsCard(
                evenSplit, onEvenSplit,
                useAllNetworks, onUseAllNetworks,
                autoPause, onAutoPause,
                startOnBoot, onStartOnBoot,
            )
            Spacer(Modifier.height(18.dp))
            VersionLine(version, update)
            Spacer(Modifier.height(6.dp))
            Text(
                "Android port of net-merge by Rohit Mahto · MIT",
                color = p.muted.copy(alpha = 0.7f),
                fontSize = 12.sp,
            )
        }
    }
}

@Composable
private fun Header(phase: Engine.Phase, networks: Int) {
    val p = LocalPalette.current
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            "net-merge",
            fontSize = 28.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
        )
        AnimatedContent(
            targetState = phase to networks,
            transitionSpec = { (fadeIn(tween(300)) + slideInVertically { it / 2 }) togetherWith fadeOut(tween(200)) },
            label = "status",
        ) { (ph, n) ->
            val (icon, text, color) = when (ph) {
                Engine.Phase.OFF -> Triple(R.drawable.ic_power, "Off", p.muted)
                Engine.Phase.STARTING -> Triple(R.drawable.ic_sync, "Connecting", p.warn)
                Engine.Phase.PAUSED -> Triple(R.drawable.ic_pause_circle, "Paused", p.warn)
                Engine.Phase.ON -> when (n) {
                    0 -> Triple(R.drawable.ic_hourglass_top, "Waiting for networks", p.warn)
                    1 -> Triple(R.drawable.ic_merge, "1 network", p.warn)
                    else -> Triple(R.drawable.ic_merge, "$n networks", p.good)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                Ico(icon, color, 18.dp)
                Spacer(Modifier.width(6.dp))
                Text(text, color = color, fontSize = 15.sp)
            }
        }
    }
}

@Composable
private fun CombinedSpeed(phase: Engine.Phase, stats: List<Stats>) {
    val p = LocalPalette.current
    val down by animateFloatAsState(stats.sumOf { it.rateIn }.toFloat(), tween(800), label = "down")
    val up by animateFloatAsState(stats.sumOf { it.rateOut }.toFloat(), tween(800), label = "up")
    val alpha by animateFloatAsState(if (phase == Engine.Phase.ON) 1f else 0.35f, tween(500), label = "a")
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
        Text(
            Stats.rate((down + up).toDouble()),
            fontSize = 40.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onBackground.copy(alpha = alpha),
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            SpeedLabel(R.drawable.ic_arrow_downward, "Download", down, p.wifi.copy(alpha = alpha))
            SpeedLabel(R.drawable.ic_arrow_upward, "Upload", up, p.cell.copy(alpha = alpha))
        }
    }
}

@Composable
private fun SpeedLabel(icon: Int, label: String, value: Float, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Ico(icon, color, 18.dp, label)
        Spacer(Modifier.width(4.dp))
        Text(Stats.rate(value.toDouble()), color = MaterialTheme.colorScheme.onBackground, fontSize = 15.sp, fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    val p = LocalPalette.current
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(p.card)
            .padding(18.dp),
    ) { content() }
}

fun colorFor(name: String, p: Palette): Color = when {
    name.startsWith("Wi-Fi") -> p.wifi
    name.startsWith("Ethernet") -> p.eth
    else -> p.cell
}

fun iconFor(name: String): Int = when {
    name.startsWith("Wi-Fi") -> R.drawable.ic_wifi
    name.startsWith("Ethernet") -> R.drawable.ic_ethernet
    else -> R.drawable.ic_cell
}

@Composable
private fun ChartCard(stats: List<Stats>, history: Map<String, List<Float>>) {
    val p = LocalPalette.current
    Card {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Ico(R.drawable.ic_history, p.muted, 16.dp, "Last minute")
                Text(" 60 s", color = p.muted, fontSize = 13.sp)
            }
            Spacer(Modifier.height(10.dp))
            LiveChart(
                series = stats.map { colorFor(it.name, p) to (history[it.name] ?: emptyList()) },
                modifier = Modifier.fillMaxWidth().height(130.dp).clip(RoundedCornerShape(10.dp)),
            )
        }
    }
}

@Composable
private fun NetworkCard(s: Stats, all: List<Stats>, index: Int, onLimit: (String, Double) -> Unit) {
    val p = LocalPalette.current
    var picking by remember { mutableStateOf(false) }
    if (picking) {
        LimitDialog(
            name = s.name,
            current = s.limitMbps,
            onPick = { onLimit(s.name, it); picking = false },
            onDismiss = { picking = false },
        )
    }
    val color = colorFor(s.name, p)
    val total = all.sumOf { it.rateIn + it.rateOut }
    val share by animateFloatAsState(
        if (total > 0) ((s.rateIn + s.rateOut) / total).toFloat() else 0f,
        tween(900, easing = FastOutSlowInEasing), label = "share",
    )
    val statusColor by animateColorAsState(
        when (s.status) {
            "up" -> p.good
            "checking" -> p.warn
            else -> p.bad
        },
        tween(500), label = "status",
    )
    val pulse = rememberInfiniteTransition(label = "pulse")
    val dot by pulse.animateFloat(
        0.4f, 1f, infiniteRepeatable(tween(900 + index * 150), RepeatMode.Reverse), label = "dot",
    )
    Card {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(42.dp).clip(CircleShape).background(color.copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(iconFor(s.name)),
                        contentDescription = null, tint = color, modifier = Modifier.size(22.dp),
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(s.name, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Canvas(Modifier.size(8.dp)) {
                            drawCircle(statusColor.copy(alpha = if (s.status == "up") dot else 1f))
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(s.status, color = statusColor, fontSize = 13.sp)
                        Spacer(Modifier.width(10.dp))
                        Ico(R.drawable.ic_link, p.muted, 14.dp, "open connections")
                        Text(" ${s.active}", color = p.muted, fontSize = 13.sp)
                        if (s.state6 == "up") Text("   IPv6", color = p.muted, fontSize = 13.sp)
                    }
                }
                Text(
                    "${(share * 100).toInt()}%",
                    fontSize = 22.sp, fontWeight = FontWeight.Bold, color = color,
                    textAlign = TextAlign.End,
                )
            }
            Spacer(Modifier.height(14.dp))
            // Share of the combined traffic this network is carrying right now.
            Canvas(Modifier.fillMaxWidth().height(8.dp)) {
                val r = CornerRadius(size.height / 2)
                drawRoundRect(p.muted.copy(alpha = 0.18f), cornerRadius = r)
                drawRoundRect(
                    Brush.horizontalGradient(listOf(color.copy(alpha = 0.6f), color)),
                    size = size.copy(width = size.width * share), cornerRadius = r,
                )
            }
            Spacer(Modifier.height(12.dp))
            Row {
                Metric(R.drawable.ic_download, "Download", Stats.rate(s.rateIn), Modifier.weight(1f))
                Metric(R.drawable.ic_upload, "Upload", Stats.rate(s.rateOut), Modifier.weight(1f))
                Metric(R.drawable.ic_data_usage, "Moved", Stats.size((s.bytesIn + s.bytesOut).toDouble()), Modifier.weight(1f))
            }
            Spacer(Modifier.height(12.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { picking = true }
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Ico(R.drawable.ic_speed, p.muted, 18.dp, "Speed limit")
                Spacer(Modifier.weight(1f))
                if (s.limitMbps > 0) {
                    Text(Stats.limitText(s.limitMbps), color = p.warn, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                } else {
                    Ico(R.drawable.ic_all_inclusive, MaterialTheme.colorScheme.onSurface, 18.dp, "Unlimited")
                }
                Ico(R.drawable.ic_chevron_right, p.muted, 18.dp)
            }
        }
    }
}

@Composable
private fun Metric(icon: Int, label: String, value: String, modifier: Modifier) {
    val p = LocalPalette.current
    Column(modifier) {
        Ico(icon, p.muted, 16.dp, label)
        Text(value, color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp, fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun WaitingCard() {
    val p = LocalPalette.current
    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Ico(R.drawable.ic_hourglass_top, p.warn, 22.dp)
            Spacer(Modifier.width(12.dp))
            Text("Turn on Wi-Fi or mobile data, or plug in Ethernet.", color = p.muted, fontSize = 14.sp)
        }
    }
}

@Composable
private fun IntroCard() {
    val p = LocalPalette.current
    Card {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Ico(R.drawable.ic_wifi, p.wifi, 20.dp, "Wi-Fi")
                Ico(R.drawable.ic_add, p.muted, 14.dp, Modifier.padding(horizontal = 6.dp))
                Ico(R.drawable.ic_cell, p.cell, 20.dp, "mobile data")
                Ico(R.drawable.ic_add, p.muted, 14.dp, Modifier.padding(horizontal = 6.dp))
                Ico(R.drawable.ic_ethernet, p.eth, 20.dp, "Ethernet")
                Spacer(Modifier.width(10.dp))
                Text("Use them all at once", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Each new connection goes over the network with the most room, so apps that open many connections get faster.",
                color = p.muted, fontSize = 14.sp, lineHeight = 20.sp,
            )
        }
    }
}

/** The same choices as the PC version's menu, plus any other speed. */
private val limitPresets = listOf(1.0, 2.0, 5.0, 10.0, 20.0, 50.0, 100.0)

@Composable
private fun LimitDialog(name: String, current: Double, onPick: (Double) -> Unit, onDismiss: () -> Unit) {
    val p = LocalPalette.current
    var other by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val submit = {
        runCatching { netmerge.Netmerge.parseLimit(other) }
            .onSuccess(onPick)
            .onFailure { e ->
                error = e.message?.replaceFirstChar { it.uppercase() } ?: "Enter a speed in Mbit/s, like 50 or 7.5"
            }
        Unit
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Speed limit for $name") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "Caps downloads and uploads on this network, across all of its connections. It takes effect at once.",
                    color = p.muted, fontSize = 13.sp, lineHeight = 18.sp,
                )
                Spacer(Modifier.height(8.dp))
                LimitChoice("Unlimited", current <= 0) { onPick(0.0) }
                for (m in limitPresets) {
                    LimitChoice(Stats.limitText(m), kotlin.math.abs(current - m) < 0.01) { onPick(m) }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = other,
                    onValueChange = { other = it; error = null },
                    label = { Text("Other speed, in Mbit/s") },
                    singleLine = true,
                    isError = error != null,
                    supportingText = error?.let { e -> { Text(e) } },
                    // The keyboard covers the Set button on most phones, so its tick has to work too.
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (other.isNotBlank()) submit() }),
                )
            }
        },
        confirmButton = {
            TextButton(enabled = other.isNotBlank(), onClick = submit) { Text("Set") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun LimitChoice(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Spacer(Modifier.width(4.dp))
        Text(label, color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp)
    }
}

@Composable
private fun LimitsCard() {
    val p = LocalPalette.current
    Card {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 6.dp)) {
                Ico(R.drawable.ic_info, p.muted, 18.dp)
                Spacer(Modifier.width(8.dp))
                Text("What it can't do", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
            }
            InfoRow(
                R.drawable.ic_commit, p.warn, "One connection, one network",
                "A Play Store download, a single browser download or one video mostly use one connection, so they don't get faster, and they use only one network at a time.",
            )
            InfoRow(
                R.drawable.ic_call_split, p.warn, "Many connections add up",
                "Speed adds up when an app opens many connections at once, like a download manager (ADM) with several parts, or a torrent.",
            )
            InfoRow(
                R.drawable.ic_alt_route, p.warn, "Needs separate paths",
                "Two networks only add up if each reaches the internet by its own path, and the total can't beat the two speeds added together.",
            )
            InfoRow(
                R.drawable.ic_vpn_lock, p.warn, "One VPN at a time",
                "Android allows one VPN app at a time, so net-merge can't run next to another VPN.",
            )
            InfoRow(
                R.drawable.ic_data_usage, p.warn, "Mobile data stays on",
                "It counts against your plan while this runs. Some sites tie your login to one address and may ask you to log in again.",
            )
        }
    }
}

@Composable
private fun SupportCard() {
    val p = LocalPalette.current
    val uri = LocalUriHandler.current
    Card {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Ico(R.drawable.ic_favorite, p.bad, 18.dp)
                Spacer(Modifier.width(8.dp))
                Text("Support net-merge", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
            }
            Text("Free, no ads, no tracking. A tip keeps it going.", color = p.muted, fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = { uri.openUri("https://buymeacoffee.com/rohit267") }, modifier = Modifier.weight(1f)) {
                    Ico(R.drawable.ic_coffee, p.cell, 18.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Coffee")
                }
                OutlinedButton(onClick = { uri.openUri("https://paypal.me/champdev") }, modifier = Modifier.weight(1f)) {
                    Ico(R.drawable.ic_payments, p.wifi, 18.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("PayPal")
                }
            }
        }
    }
}

@Composable
private fun VersionLine(version: String, update: String?) {
    val p = LocalPalette.current
    val uri = LocalUriHandler.current
    Row(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable { uri.openUri(UpdateCheck.RELEASES) }
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (update != null) {
            Ico(R.drawable.ic_system_update, p.good, 16.dp)
            Spacer(Modifier.width(6.dp))
        }
        Text(
            if (update != null) "Update to $update" else "v$version",
            color = if (update != null) p.good else p.muted,
            fontSize = 13.sp,
            fontWeight = if (update != null) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

@Composable
private fun Ico(icon: Int, tint: Color, size: Dp, label: String? = null, modifier: Modifier = Modifier) {
    Icon(painterResource(icon), label, tint = tint, modifier = modifier.size(size))
}

@Composable
private fun Ico(icon: Int, tint: Color, size: Dp, modifier: Modifier) = Ico(icon, tint, size, null, modifier)

/** An icon and a short title; the explanation opens on tap. */
@Composable
private fun InfoRow(icon: Int, tint: Color, title: String, detail: String, trailing: @Composable () -> Unit = {}) {
    val p = LocalPalette.current
    var open by remember { mutableStateOf(false) }
    val turn by animateFloatAsState(if (open) 180f else 0f, tween(250), label = "turn")
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable { open = !open }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(36.dp).clip(CircleShape).background(tint.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) { Ico(icon, tint, 20.dp) }
                Spacer(Modifier.width(12.dp))
                Text(
                    title, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Ico(R.drawable.ic_expand_more, p.muted, 20.dp, if (open) "Hide details" else "Show details", Modifier.rotate(turn))
            }
            trailing()
        }
        AnimatedVisibility(
            open,
            enter = expandVertically(tween(250)) + fadeIn(tween(250)),
            exit = shrinkVertically(tween(200)) + fadeOut(tween(150)),
        ) {
            Text(detail, color = p.muted, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(start = 48.dp, top = 2.dp, bottom = 6.dp))
        }
    }
}

@Composable
private fun SettingRow(icon: Int, title: String, text: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val p = LocalPalette.current
    InfoRow(icon, if (checked) p.good else p.muted, title, text) {
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedTrackColor = p.good),
        )
    }
}

@Composable
private fun SettingsCard(
    evenSplit: Boolean,
    onEvenSplit: (Boolean) -> Unit,
    useAllNetworks: Boolean,
    onUseAllNetworks: (Boolean) -> Unit,
    autoPause: Boolean,
    onAutoPause: (Boolean) -> Unit,
    startOnBoot: Boolean,
    onStartOnBoot: (Boolean) -> Unit,
) {
    Card {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingRow(
                R.drawable.ic_balance,
                "Split evenly",
                "Give every network the same share of new connections instead of following their speed. " +
                    "Only helps when your networks are about as fast as each other.",
                evenSplit, onEvenSplit,
            )
            SettingRow(
                R.drawable.ic_hub,
                "Use all networks",
                "Use IPv6 only if every network has it, so apps use all of them. Off: IPv6 is allowed and " +
                    "goes only over the networks that have it.",
                useAllNetworks, onUseAllNetworks,
            )
            SettingRow(
                R.drawable.ic_pause_circle,
                "Pause with one network",
                "Pauses by itself when only one network is connected, and starts again when a second one " +
                    "connects. A Wi-Fi without internet, like a camera's, keeps it on so the internet stays on " +
                    "mobile data. Switching it on or off by hand always wins.",
                autoPause, onAutoPause,
            )
            SettingRow(
                R.drawable.ic_restart_alt,
                "Start with the phone",
                "Starts net-merge after a restart. The first time, it asks for the VPN permission.",
                startOnBoot, onStartOnBoot,
            )
        }
    }
}
