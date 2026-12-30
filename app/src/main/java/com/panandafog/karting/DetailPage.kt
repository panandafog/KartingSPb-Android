package com.panandafog.karting

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy

// Let the opaque surface cover the whole window. Only its content needs system bar insets.
internal val fullScreenDialogProperties = fullScreenProperties(SecureFlagPolicy.Inherit)
internal val secureFullScreenDialogProperties = fullScreenProperties(SecureFlagPolicy.SecureOn)

private fun fullScreenProperties(policy: SecureFlagPolicy) = DialogProperties(
    securePolicy = policy,
    usePlatformDefaultWidth = false,
    decorFitsSystemWindows = false
)

@Composable
internal fun DetailPage(title: String, close: () -> Unit, properties: DialogProperties = fullScreenDialogProperties,
                        content: @Composable () -> Unit) {
    Dialog(onDismissRequest = close, properties = properties) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalIconButton(close) { Icon(painterResource(R.drawable.back), stringResource(R.string.back)) }
                    Text(title, Modifier.padding(start = 8.dp), style = MaterialTheme.typography.titleLarge, maxLines = 2)
                }
                HeaderDivider()
                CompositionLocalProvider(LocalDockInset provides 0.dp, content = content)
            }
        }
    }
}
