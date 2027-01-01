package io.github.pahwaranger.podcasts.ui

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.pahwaranger.podcasts.R
import io.github.pahwaranger.podcasts.Storage

/** Downloads are often less than 1% of a phone, which would be too thin to see. */
private const val THINNEST = 0.016f

/** How full the phone is, and how much of that is downloads. */
@Composable
fun StorageBar(storage: Storage, downloads: Long, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val other = (storage.total - storage.free - downloads).coerceAtLeast(0)
    val otherColor = colors.secondary.copy(alpha = 0.55f)
    Column(modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth().height(12.dp).clip(CircleShape), Arrangement.spacedBy(2.dp)) {
            @Composable fun Part(bytes: Long, look: Modifier) {
                if (bytes > 0) Box(Modifier.weight((bytes.toFloat() / storage.total).coerceAtLeast(THINNEST)).fillMaxHeight().then(look))
            }
            Part(downloads, Modifier.background(colors.primary))
            Part(other, Modifier.background(otherColor))
            Part(storage.free, Modifier.free(RoundedCornerShape(topEnd = 6.dp, bottomEnd = 6.dp)))
        }
        FlowRow(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Arrangement.spacedBy(8.dp)) {
            Key(R.string.downloads, downloads, Modifier.background(colors.primary, CircleShape))
            Key(R.string.storage_other, other, Modifier.background(otherColor, CircleShape))
            Key(R.string.storage_free, storage.free, Modifier.free(CircleShape), if (storage.nearlyFull) colors.error else colors.onSurface)
        }
    }
}

@Composable
private fun Modifier.free(shape: Shape) =
    background(MaterialTheme.colorScheme.surfaceContainerHighest, shape).border(1.dp, MaterialTheme.colorScheme.outline, shape)

@Composable
private fun Key(name: Int, bytes: Long, dot: Modifier, color: Color = MaterialTheme.colorScheme.onSurface) {
    Row(Modifier.semantics(mergeDescendants = true) {}, Arrangement.spacedBy(8.dp)) {
        Box(Modifier.padding(top = 4.dp).size(10.dp).then(dot))
        Column {
            Text(stringResource(name), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            Text(Formatter.formatShortFileSize(LocalContext.current, bytes), color = color, style = MaterialTheme.typography.titleSmall)
        }
    }
}
