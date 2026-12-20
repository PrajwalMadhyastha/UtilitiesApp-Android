package com.prajwal.utilities.tools.devices.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.PowerOff
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.prajwal.utilities.tools.devices.data.BridgeError

internal val OnGreen = Color(0xFF10B981)
internal val OffGrey = Color(0xFF9CA3AF)
internal val WarnAmber = Color(0xFFF59E0B)

/** Small online/offline dot. */
@Composable
internal fun StatusDot(online: Boolean, size: Dp = 8.dp) {
    Box(
        Modifier
            .size(size)
            .background(if (online) OnGreen else MaterialTheme.colorScheme.error, CircleShape)
    )
}

/**
 * Explains a bridge error in the place it happened. Settings problems (no token, 401, bad URL,
 * blocked cleartext) get an "Open settings" action; the rest get "Retry".
 */
@Composable
internal fun BridgeErrorCard(
    error: BridgeError,
    onRetry: (() -> Unit)?,
    onOpenSettings: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    val icon: ImageVector = when (error) {
        is BridgeError.NoToken, is BridgeError.Unauthorized -> Icons.Default.Key
        is BridgeError.PlugOffline -> Icons.Default.PowerOff
        is BridgeError.Unreachable -> Icons.Default.CloudOff
        else -> Icons.Default.ErrorOutline
    }
    val hint: String? = when (error) {
        is BridgeError.NoToken -> "Paste the device-bridge token to connect."
        is BridgeError.Unauthorized -> "The token was rejected (401). Paste the current one."
        is BridgeError.PlugOffline -> "The bridge can't reach the plug. Check its power and Wi-Fi."
        is BridgeError.Unreachable -> "Check you're on the home Wi-Fi or Tailscale is connected." +
            (error.cause?.let { "\n($it)" } ?: "")
        else -> null
    }
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
                Spacer(Modifier.width(12.dp))
                Text(
                    error.message,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
            }
            if (hint != null) {
                Spacer(Modifier.height(6.dp))
                Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (error.needsSettings && onOpenSettings != null) {
                    TextButton(onClick = onOpenSettings) { Text("Open settings") }
                } else if (onRetry != null) {
                    TextButton(onClick = onRetry) { Text("Retry") }
                }
            }
        }
    }
}

@Composable
internal fun LoadingBox(modifier: Modifier = Modifier, height: Dp = 160.dp) {
    Box(modifier.fillMaxWidth().height(height), contentAlignment = Alignment.Center) {
        CircularProgressIndicator()
    }
}

@Composable
internal fun EmptyBox(text: String, modifier: Modifier = Modifier, height: Dp = 140.dp) {
    Box(modifier.fillMaxWidth().height(height).padding(16.dp), contentAlignment = Alignment.Center) {
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
internal fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier = modifier.padding(bottom = 8.dp),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold
    )
}
