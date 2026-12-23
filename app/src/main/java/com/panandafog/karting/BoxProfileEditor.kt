package com.panandafog.karting

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

internal class BoxEditor(profile: BoxProfile) {
    var fields by mutableStateOf(profile.fields)
    var saved by mutableStateOf(fields.trimmed())
    var image by mutableStateOf<Bitmap?>(null)
    var preparing by mutableStateOf(false)
    var error by mutableStateOf<Int?>(null)
    var crop by mutableStateOf(PhotoCrop())
    val canSave get() = !preparing && (fields.trimmed() != saved || image != null)
}

internal fun decodePortrait(resolver: ContentResolver, uri: Uri): Bitmap {
    require(uri.scheme == ContentResolver.SCHEME_CONTENT)
    return ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val size = info.size
        val scale = 1536f / maxOf(size.width, size.height)
        if (scale < 1f) decoder.setTargetSize((size.width * scale).roundToInt().coerceAtLeast(1),
            (size.height * scale).roundToInt().coerceAtLeast(1))
    }
}

// Store the centre in source pixels. The preview and exported JPEG use the same rectangle.
internal data class PhotoCrop(val zoom: Float = 1f, val cx: Float? = null, val cy: Float? = null) {
    fun move(w: Int, h: Int, scale: Float, dx: Float, dy: Float, x: Float, y: Float): PhotoCrop {
        val next = (zoom * scale).coerceIn(1f, 6f)
        val before = minOf(w, h) / zoom
        val after = minOf(w, h) / next
        fun center(value: Float?, span: Int, pan: Float, focus: Float) =
            ((value ?: span / 2f) + (focus - 0.5f) * (before - after) - pan * after)
                .coerceIn(after / 2, span - after / 2)
        return PhotoCrop(next, center(cx, w, dx, x), center(cy, h, dy, y))
    }

    data class Square(val x: Int, val y: Int, val side: Int)
    fun square(w: Int, h: Int): Square {
        val side = (minOf(w, h) / zoom).roundToInt().coerceAtLeast(1)
        fun origin(center: Float?, span: Int) =
            ((center ?: span / 2f) - side / 2f).roundToInt().coerceIn(0, span - side)
        return Square(origin(cx, w), origin(cy, h), side)
    }

    fun encode(image: Bitmap): Pair<Bitmap, ByteArray> {
        val (x, y, side) = square(image.width, image.height)
        val size = minOf(side, 640)
        val result = createBitmap(size, size)
        android.graphics.Canvas(result).apply {
            drawColor(android.graphics.Color.WHITE)
            drawBitmap(image, android.graphics.Rect(x, y, x + side, y + side), android.graphics.Rect(0, 0, size, size),
                android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
        }
        val bytes = ByteArrayOutputStream()
        check(result.compress(Bitmap.CompressFormat.JPEG, 90, bytes))
        return result to bytes.toByteArray()
    }
}

@Composable
private fun CropFrame(draft: BoxEditor, image: Bitmap, enabled: Boolean) {
    val bitmap = remember(image) { image.asImageBitmap() }
    Canvas(Modifier.widthIn(max = 340.dp).fillMaxWidth().aspectRatio(1f).background(Color.White)
        .border(2.dp, Color.White).pointerInput(image, enabled) {
            if (enabled) detectTransformGestures { center, pan, zoom, _ ->
                draft.crop = draft.crop.move(image.width, image.height, zoom, pan.x / size.width, pan.y / size.height,
                    center.x / size.width, center.y / size.height)
            }
        }) {
        val (x, y, side) = draft.crop.square(image.width, image.height)
        drawImage(bitmap, IntOffset(x, y), IntSize(side, side), IntOffset.Zero,
            IntSize(size.width.roundToInt(), size.height.roundToInt()))
    }
    Caption(stringResource(R.string.box_crop))
}

@Composable
internal fun ProfileEditor(account: BoxAccount, club: BoxClub, profile: BoxProfile, draft: BoxEditor) {
    val book = LocalPilots.current
    val enabled = !account.busy && !draft.preparing
    val picker = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
        if (uri != null && account.editor === draft) account.choosePhoto(uri)
    }
    DetailPage(stringResource(R.string.box_edit), account::cancelEdit) {
        Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val photo = draft.image
            if (photo != null) CropFrame(draft, photo, enabled)
            else PilotAvatar(PilotRow(null, profile.personId, profile.name), large = true)
            if (draft.preparing) CircularProgressIndicator()
            OutlinedButton({ picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }, enabled = enabled) {
                Text(stringResource(R.string.box_pick))
            }
            if (photo != null) TextButton({ draft.image = null }, enabled = enabled) {
                Text(stringResource(R.string.box_discard))
            }
            val fields = draft.fields
            OutlinedTextField(fields.firstName, { draft.fields = draft.fields.copy(firstName = it) },
                Modifier.fillMaxWidth(), enabled, singleLine = true, label = { Text(stringResource(R.string.box_first)) })
            OutlinedTextField(fields.name, { draft.fields = draft.fields.copy(name = it) },
                Modifier.fillMaxWidth(), enabled, singleLine = true, label = { Text(stringResource(R.string.box_last)) })
            OutlinedTextField(fields.alias, { draft.fields = draft.fields.copy(alias = it) },
                Modifier.fillMaxWidth(), enabled, singleLine = true, label = { Text(stringResource(R.string.box_alias)) })
            Caption(stringResource(R.string.box_save_note, stringResource(R.string.club, stringResource(club.title))))
            draft.error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
            if (account.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            Button({ account.saveProfile(book) }, Modifier.fillMaxWidth(), enabled = enabled && draft.canSave) {
                Text(stringResource(R.string.box_save))
            }
        }
    }
}
