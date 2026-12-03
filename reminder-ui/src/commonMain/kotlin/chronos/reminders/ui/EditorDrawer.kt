package chronos.reminders.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable
fun EditorDrawer(
    open: Boolean,
    canClose: Boolean,
    onClose: () -> Unit,
    editor: @Composable () -> Unit,
    content: @Composable () -> Unit
) {
    BoxWithConstraints(Modifier.fillMaxSize().onPreviewKeyEvent {
        if (open && it.type == KeyEventType.KeyUp && it.key == Key.Escape) {
            if (canClose) onClose()
            true
        } else false
    }) {
        val side = maxWidth >= 800.dp
        val sideWidth = if (open && side) (maxWidth * .42f).coerceIn(400.dp, 520.dp) else 0.dp
        val modal = open && !side
        // Keep list and editor in their original composition slots when the window is resized.
        Box(Modifier.fillMaxSize().padding(end = sideWidth).then(
            if (modal) Modifier.clearAndSetSemantics {} else Modifier
        )) { content() }

        if (open) {
            DrawerBackHandler { if (canClose) onClose() }
            val palette = MaterialTheme.colorScheme
            if (modal) Box(Modifier.fillMaxSize().background(palette.scrim.copy(alpha = .32f))
                .clickable(indication = null, interactionSource = null) { if (canClose) onClose() }
                .clearAndSetSemantics {})
            val focus = remember { FocusRequester() }
            Surface(
                modifier = Modifier.align(if (side) Alignment.TopEnd else Alignment.BottomCenter)
                    .then(if (side) Modifier.width(sideWidth).fillMaxHeight() else Modifier.fillMaxWidth().fillMaxHeight(.94f))
                    .focusRequester(focus).focusable().semantics { paneTitle = "编辑抽屉" },
                color = palette.surfaceContainerLow,
                shape = if (side) RectangleShape else RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                border = if (side) BorderStroke(1.dp, palette.outlineVariant) else null
            ) {
                Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) { editor() }
            }
            LaunchedEffect(Unit) { focus.requestFocus() }
        }
    }
}

@Composable
internal expect fun DrawerBackHandler(onBack: () -> Unit)

@Composable
fun EditorForm(
    title: String,
    busy: Boolean,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
    saveLabel: String = "保存",
    dismissLabel: String = "取消",
    error: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        Text(title, Modifier.padding(horizontal = 20.dp, vertical = 12.dp).semantics { heading() },
            style = MaterialTheme.typography.headlineSmall)
        HorizontalDivider()
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content
        )
        HorizontalDivider()
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, androidx.compose.ui.Alignment.End)) {
                TextButton(onClick = onDismiss, enabled = !busy) { Text(dismissLabel) }
                Button(onClick = onSave, enabled = !busy) { Text(if (busy) "保存中…" else saveLabel) }
            }
        }
    }
}
