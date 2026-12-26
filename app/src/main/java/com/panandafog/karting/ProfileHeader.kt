package com.panandafog.karting

import android.graphics.Bitmap
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun ProfileHeader(
    name: String, photo: Bitmap?, payload: String?, nickname: String? = null,
    code: String? = null, titleId: Int = R.string.license,
    waiting: Boolean = false, onOpenCode: (() -> Unit)? = null
) {
    // Loading the full-size image replaces the thumbnail while the viewer may already be open.
    var preview by remember(photo != null) { mutableStateOf(false) }
    var expanded by remember(payload) { mutableStateOf(false) }
    val image = payload?.let { rememberQR(it) }
    val title = stringResource(titleId)
    val portrait = if (photo == null) Modifier else Modifier.clip(CircleShape).clickable { preview = true }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (payload != null || waiting) {
            BoxWithConstraints(Modifier.widthIn(max = 330.dp).fillMaxWidth()) {
                val side = ((maxWidth - 18.dp) / 3).coerceAtLeast(0.dp)
                Row(Modifier.heightIn(min = maxWidth / 1.5f),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    Portrait(photo, name, portrait.size(side * 2))
                    Column(Modifier.width(side).clip(RoundedCornerShape(14.dp))
                        .clickable(enabled = payload != null, onClick = onOpenCode ?: { expanded = true }),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(side * .9f).background(Color.White, RoundedCornerShape(14.dp)).padding(4.dp)) {
                            QRImage(image, null)
                        }
                        BasicText(title, maxLines = 2, style = TextStyle(textAlign = TextAlign.Center,
                            color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold),
                            autoSize = TextAutoSize.StepBased(12.sp, 15.sp))
                    }
                }
            }
        } else {
            Portrait(photo, name, portrait.size(180.dp))
        }
        Text(name, textAlign = TextAlign.Center, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        nickname?.let { Text(it, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    if (preview && photo != null) PhotoPreview(photo) { preview = false }
    if (expanded && payload != null) {
        LicenseCard(title, name, nickname, photo, image, code) { expanded = false }
    }
}

@Composable
private fun Portrait(photo: Bitmap?, name: String, modifier: Modifier) {
    Box(modifier.clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center) {
        if (photo != null) Image(photo.asImageBitmap(), stringResource(R.string.primo_photo),
            Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Text(name.take(1).uppercase(), style = MaterialTheme.typography.headlineLarge)
    }
}

@Composable
private fun PhotoPreview(photo: Bitmap, close: () -> Unit) {
    Dialog(onDismissRequest = close, properties = fullScreenDialogProperties) {
        var zoom by remember { mutableFloatStateOf(1f) }
        var offset by remember { mutableStateOf(Offset.Zero) }
        Box(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding(), contentAlignment = Alignment.Center) {
            Image(photo.asImageBitmap(), stringResource(R.string.primo_photo),
                Modifier.fillMaxWidth().aspectRatio(photo.width.toFloat() / photo.height)
                    .pointerInput(photo) {
                        detectTransformGestures { _, pan, scale, _ ->
                            zoom = (zoom * scale).coerceIn(1f, 5f)
                            val limit = (zoom - 1f) / 2
                            offset = Offset((offset.x + pan.x).coerceIn(-size.width * limit, size.width * limit),
                                (offset.y + pan.y).coerceIn(-size.height * limit, size.height * limit))
                        }
                    }.graphicsLayer {
                        scaleX = zoom
                        scaleY = zoom
                        translationX = offset.x
                        translationY = offset.y
                    })
            TextButton(close, Modifier.align(Alignment.TopEnd)) { Text(stringResource(R.string.done)) }
        }
    }
}

@Composable
internal fun LicenseCard(
    title: String, name: String, nickname: String?, photo: Bitmap?, image: Result<Bitmap>?,
    code: String?, retry: (() -> Unit)? = null, close: () -> Unit
) {
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false,
        decorFitsSystemWindows = false, securePolicy = SecureFlagPolicy.SecureOn)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.safeDrawingPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
                    Text(title, Modifier.padding(horizontal = 76.dp), style = MaterialTheme.typography.titleMedium,
                        textAlign = TextAlign.Center)
                    TextButton(close, Modifier.align(Alignment.CenterEnd)) { Text(stringResource(R.string.done)) }
                }
                Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                    Box(Modifier.widthIn(max = 340.dp).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                        Column(Modifier.padding(top = 36.dp).background(Color.White, RoundedCornerShape(22.dp))
                            .padding(start = 24.dp, end = 24.dp, top = 52.dp, bottom = 24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally) {
                            BasicText(name, maxLines = 1, style = TextStyle(color = Color.Black,
                                fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center),
                                autoSize = TextAutoSize.StepBased(13.sp, 20.sp))
                            nickname?.let {
                                Text("\"$it\"", Modifier.padding(top = 4.dp), color = Color.Black,
                                    fontSize = 15.sp, textAlign = TextAlign.Center)
                            }
                            Spacer(Modifier.height(24.dp))
                            Box(Modifier.fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) {
                                if (retry != null) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text(stringResource(R.string.qr_render_failed), color = Color.Black)
                                        TextButton(onClick = retry) { Text(stringResource(R.string.primo_retry_card)) }
                                    }
                                } else QRImage(image, title)
                            }
                            if (code != null) {
                                BasicText(code, Modifier.padding(top = 16.dp), maxLines = 1,
                                    style = TextStyle(color = Color.Black, fontFamily = FontFamily.Monospace),
                                    autoSize = TextAutoSize.StepBased(13.sp, 20.sp))
                            }
                        }
                        Portrait(photo, name, Modifier.size(72.dp).border(2.dp, Color.White, CircleShape))
                    }
                }
            }
        }
    }
}

@Composable
internal fun SignInQRMenu(club: Club, payload: String) {
    var menu by remember(club, payload) { mutableStateOf(false) }
    var showingCode by remember(club, payload) { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        menu = false
        showingCode = false
    }
    Box {
        IconButton(onClick = { menu = true }) {
            Icon(painterResource(R.drawable.more_vert), stringResource(R.string.profile_options),
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.transfer)) },
                onClick = {
                    menu = false
                    showingCode = true
                }
            )
        }
    }
    if (showingCode) {
        val title = stringResource(R.string.sign_in_qr)
        AlertDialog(
            onDismissRequest = { showingCode = false },
            properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
            title = { Text(title) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(stringResource(R.string.club, stringResource(club.title)),
                        style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.transfer_warning), textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
                    Box(Modifier.fillMaxWidth().aspectRatio(1f)
                        .background(Color.White, RoundedCornerShape(18.dp)).padding(12.dp)) {
                        QRImage(rememberQR(payload), title)
                    }
                    Text(stringResource(R.string.transfer_help), textAlign = TextAlign.Center)
                }
            },
            confirmButton = {
                TextButton(onClick = { showingCode = false }) { Text(stringResource(R.string.done)) }
            }
        )
    }
}

@Composable
internal fun rememberQR(payload: String): Result<Bitmap>? = key(payload) {
    produceState<Result<Bitmap>?>(null) {
        value = withContext(Dispatchers.Default) { runCatching { licenseBitmap(payload) } }
    }.value
}

@Composable
private fun QRImage(image: Result<Bitmap>?, label: String?) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when {
            image == null -> KartingLoader()
            image.isSuccess -> Image(image.getOrThrow().asImageBitmap(), label, Modifier.fillMaxSize(),
                filterQuality = FilterQuality.None)
            else -> Text(stringResource(R.string.qr_render_failed), color = Color.Black)
        }
    }
}

internal fun licenseBitmap(content: String): Bitmap {
    require(content.isNotBlank() && content.length <= 4096)
    val size = 600
    val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size)
    val pixels = IntArray(size * size) { if (matrix[it % size, it / size]) 0xff000000.toInt() else -1 }
    return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
}
