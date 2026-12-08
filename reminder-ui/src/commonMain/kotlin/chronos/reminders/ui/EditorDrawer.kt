package chronos.reminders.ui

import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.rememberTransition
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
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
import androidx.compose.foundation.layout.offset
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.offset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
fun EditorDrawer(
    open: Boolean,
    canClose: Boolean,
    onClose: () -> Unit,
    onClosed: () -> Unit = {},
    wide: Boolean? = null,
    active: Boolean = true,
    editor: @Composable () -> Unit,
    content: @Composable () -> Unit
) {
    val target = remember { MutableTransitionState(false) }.apply { targetState = open }
    val transition = rememberTransition(target, label = "编辑抽屉")
    val progress by transition.animateFloat(
        transitionSpec = {
            if (targetState) tween(280, easing = LinearOutSlowInEasing)
            else tween(220, easing = FastOutLinearInEasing)
        },
        label = "抽屉滑动进度"
    ) { if (it) 1f else 0f }
    val hasVisiblePortion by remember(transition) { derivedStateOf { progress > 0f } }
    val present = open || transition.currentState || hasVisiblePortion
    LaunchedEffect(present) { if (!present) onClosed() }

    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds().onPreviewKeyEvent {
        if (active && present && it.key == Key.Escape) {
            if (open && canClose && it.type == KeyEventType.KeyUp) onClose()
            true
        } else false
    }) {
        val side = wide ?: (maxWidth >= 800.dp)
        val sideWidth = (maxWidth * .42f).coerceIn(400.dp, 520.dp)
        val modal = present && !side
        // The list and form keep their composition slots across resizing and transitions.
        Box(Modifier.fillMaxSize().layout { measurable, constraints ->
            val inset = if (side) (sideWidth.toPx() * progress).roundToInt() else 0
            val list = measurable.measure(constraints.offset(horizontal = -inset))
            layout(list.width + inset, list.height) { list.placeRelative(0, 0) }
        }.then(if (modal) Modifier.clearAndSetSemantics {} else Modifier)) { content() }

        if (present) {
            if (active) DrawerBackHandler { if (open && canClose) onClose() }
            val palette = MaterialTheme.colorScheme
            if (modal) Box(Modifier.fillMaxSize()
                .drawBehind { drawRect(palette.scrim, alpha = .32f * progress) }
                .clickable(indication = null, interactionSource = null) { if (open && canClose) onClose() }
                .clearAndSetSemantics {})
            val focus = remember { FocusRequester() }
            val focusManager = LocalFocusManager.current
            Surface(
                modifier = Modifier.align(if (side) Alignment.TopEnd else Alignment.BottomCenter)
                    .then(if (side) Modifier.width(sideWidth).fillMaxHeight() else Modifier.fillMaxWidth().fillMaxHeight(.94f))
                    .offset {
                        val remaining = 1f - progress
                        if (side) IntOffset((sideWidth.toPx() * remaining).roundToInt(), 0)
                        else IntOffset(0, (maxHeight.toPx() * .94f * remaining).roundToInt())
                    }
                    .focusRequester(focus).focusable(enabled = open)
                    .then(if (open) Modifier.semantics { paneTitle = "编辑抽屉" } else Modifier.clearAndSetSemantics {}),
                color = palette.surfaceContainerLow,
                shape = if (side) RectangleShape else RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                border = if (side) BorderStroke(1.dp, palette.outlineVariant) else null
            ) {
                Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) { editor() }
                if (!open) Box(Modifier.fillMaxSize().pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                    }
                })
            }
            LaunchedEffect(open, active) {
                if (active && open) focus.requestFocus() else if (active) focusManager.clearFocus()
            }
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
