package com.example.ui.player

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.example.remote.QrCodeMatrixGenerator
import com.example.player.YouTubeUrlParser
import com.example.ui.components.tvFocusHighlight
import com.example.ui.remote.QrCodeCanvas

internal fun youTubeHandoffUrl(videoId: String, positionMs: Long, short: Boolean = false): String {
    require(YouTubeUrlParser.isValidVideoId(videoId))
    val base = if (short) "https://youtu.be/$videoId" else "https://www.youtube.com/watch?v=$videoId"
    val seconds = positionMs.coerceAtLeast(0) / 1000
    return if (seconds == 0L) base else base + (if (short) "?" else "&") + "t=${seconds}s"
}

/** Android TV can resolve HTTPS to a placeholder that only displays a missing-app toast. */
internal fun openYouTube(context: Context, videoId: String, positionMs: Long): Boolean {
    val url = youTubeHandoffUrl(videoId, positionMs).toUri()
    val intent = Intent(Intent.ACTION_VIEW, url)
    val target = intent.resolveActivity(context.packageManager) ?: return false
    if (target.packageName == "com.android.tv.frameworkpackagestubs") return false
    return try {
        context.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}

@Composable
internal fun YouTubeLinkDialog(videoId: String, positionMs: Long, onDismiss: () -> Unit) {
    val url = youTubeHandoffUrl(videoId, positionMs, short = true)
    val matrix = remember(url) { QrCodeMatrixGenerator.generate(url) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Open on another device") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("No YouTube app or browser is available here. Scan the code or open this link on another device.")
                QrCodeCanvas(matrix, Modifier.size(172.dp).background(Color.White).padding(14.dp))
                SelectionContainer { Text(url) }
            }
        },
        confirmButton = {
            val closeFocus = rememberRecoveryFocus(url)
            TextButton(onClick = onDismiss, modifier = Modifier.focusRequester(closeFocus).tvFocusHighlight()) {
                Text("Close")
            }
        }
    )
}
