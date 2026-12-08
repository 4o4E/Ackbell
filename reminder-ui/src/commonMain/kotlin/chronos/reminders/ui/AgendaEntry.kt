package chronos.reminders.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Material Symbols (24px, filled): Alarm and Notifications. Compose applies the theme tint.
internal fun materialSymbol(name: String, path: String, fillType: PathFillType = PathFillType.NonZero) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
    addPath(PathParser().parsePathString(path).toNodes(), pathFillType = fillType, fill = SolidColor(Color.Black))
}.build()
private val alarmIcon = materialSymbol("Alarm", "M22 5.72l-4.6-3.86-1.29 1.53 4.6 3.86L22 5.72zM7.88 3.39 6.6 1.86 2 5.71l1.29 1.53 4.59-3.85zM12 4a9 9 0 1 0 0 18 9 9 0 0 0 0-18zm0 16a7 7 0 1 1 0-14 7 7 0 0 1 0 14zm.5-12H11v6l4.75 2.85.75-1.23-4-2.37V8z")
private val bellIcon = materialSymbol("Notifications", "M12 22c1.1 0 2-.9 2-2h-4c0 1.1.9 2 2 2zm6-6v-5c0-3.07-1.63-5.64-4.5-6.32V4a1.5 1.5 0 0 0-3 0v.68C7.64 5.36 6 7.93 6 11v5l-2 2v1h16v-1l-2-2z")

enum class AgendaKind { Alarm, Notification }

@Composable
fun AgendaEntry(kind: AgendaKind, title: String, time: String, subtitle: String, enabled: Boolean,
                onOpen: () -> Unit, onEnabled: (Boolean) -> Unit, originalTime: String? = null,
                interactive: Boolean = true) {
    val alarm = kind == AgendaKind.Alarm
    val palette = MaterialTheme.colorScheme
    val muted = inactiveContentColor
    val accent = if (!enabled) muted else if (alarm) palette.primary else palette.tertiary
    val switchInteraction = remember { MutableInteractionSource() }
    val switchHovered by switchInteraction.collectIsHoveredAsState()
    Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = palette.surface) {
        Row(Modifier.fillMaxWidth().heightIn(min = 68.dp).padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).clickable(enabled = interactive, onClick = onOpen).heightIn(min = 68.dp).padding(start = 12.dp, end = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(if (alarm) alarmIcon else bellIcon, if (alarm) "闹钟" else "提醒", Modifier.size(16.dp), tint = accent)
                    // Symmetric space leaves the effective time and icon centered even when the usual time is shown.
                    val cap = with(LocalDensity.current) { 15.sp.toDp() }
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.widthIn(min = 64.dp)) {
                        Box(Modifier.height(cap), contentAlignment = Alignment.BottomCenter) {
                            if (originalTime != null && originalTime != time) Text(originalTime, fontSize = 11.sp, lineHeight = 13.sp,
                                color = if (enabled) palette.onSurfaceVariant else muted, maxLines = 1,
                                modifier = Modifier.semantics { contentDescription = "平时 $originalTime" })
                        }
                        Text(time, color = accent, style = MaterialTheme.typography.headlineSmall.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Spacer(Modifier.height(cap))
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(title, color = if (enabled) palette.onSurface else muted, style = MaterialTheme.typography.titleMedium,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = if (enabled) palette.onSurfaceVariant else muted)
                }
            }
            Switch(enabled, onEnabled, Modifier
                .then(if (switchHovered) Modifier.background(palette.onSurface.copy(alpha = 0.08f), CircleShape) else Modifier)
                .semantics { contentDescription = "$title 启用" }, enabled = interactive, interactionSource = switchInteraction,
                colors = SwitchDefaults.colors(uncheckedThumbColor = muted, uncheckedBorderColor = muted))
        }
    }
}
