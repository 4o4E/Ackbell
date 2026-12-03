package chronos.reminders.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable

@Composable
internal actual fun DrawerBackHandler(onBack: () -> Unit) = BackHandler(onBack = onBack)
