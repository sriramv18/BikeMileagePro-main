package com.sriram.bikemileagepro

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsBike
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.IOException

private enum class BikePhotoStatus { LOADING, FOUND, NO_MATCH, UNAVAILABLE }

@Composable
internal fun BikePhotoCard(vehicleName: String, onEnterModel: (() -> Unit)? = null, compact: Boolean = false) {
    val model = vehicleName.trim().takeUnless {
        it.isBlank() || it.equals("My motorcycle", ignoreCase = true)
    }
    var attempt by remember(model) { mutableIntStateOf(0) }
    var photo by remember(model, attempt) { mutableStateOf<BikePhoto?>(null) }
    var status by remember(model, attempt) { mutableStateOf(BikePhotoStatus.LOADING) }

    LaunchedEffect(model, attempt) {
        if (model != null) {
            try {
                photo = BikePhotos.find(model)
                status = if (photo == null) BikePhotoStatus.NO_MATCH else BikePhotoStatus.FOUND
            } catch (_: IOException) {
                status = BikePhotoStatus.UNAVAILABLE
            }
        }
    }

    val selectedPhoto = photo
    if (selectedPhoto != null) {
        val uriHandler = LocalUriHandler.current
        Column(Modifier.fillMaxWidth()) {
            Image(
                bitmap = selectedPhoto.bitmap.asImageBitmap(),
                contentDescription = "Reference photo for $vehicleName",
                modifier = Modifier.fillMaxWidth().aspectRatio(if (compact) 2.8f else 1.5f).clip(RoundedCornerShape(16.dp)),
                contentScale = ContentScale.Fit
            )
            TextButton(onClick = { uriHandler.openUri(selectedPhoto.sourceUrl) }, contentPadding = PaddingValues(0.dp)) {
                Text(
                    selectedPhoto.credit.ifBlank { "Photo source and license" },
                    color = Muted, fontSize = 11.sp
                )
            }
        }
    } else {
        Surface(color = Panel, shape = RoundedCornerShape(16.dp)) {
            Column(
                Modifier.fillMaxWidth().padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(Icons.AutoMirrored.Filled.DirectionsBike, contentDescription = null, tint = Teal)
                Text(
                    when {
                        model == null -> "Enter a make and model to find a bike photo."
                        status == BikePhotoStatus.UNAVAILABLE -> "Photo lookup unavailable."
                        status == BikePhotoStatus.NO_MATCH -> "No matching photo found for $model."
                        else -> "Finding a photo for $model…"
                    },
                    color = Muted, fontSize = 12.sp
                )
                if (model == null && onEnterModel != null) {
                    TextButton(onClick = onEnterModel) { Text("Enter bike details") }
                } else if (status == BikePhotoStatus.UNAVAILABLE) {
                    TextButton(onClick = { attempt++ }) { Text("Retry photo lookup") }
                }
            }
        }
    }
}
