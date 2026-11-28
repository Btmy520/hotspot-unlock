package com.btmy.wifi7hotspot.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.btmy.wifi7hotspot.ui.theme.AppPillShape
import com.btmy.wifi7hotspot.ui.theme.AppSpacing
import com.btmy.wifi7hotspot.ui.theme.AppTheme

/**
 * Isolates the experimental Material 3 Expressive `LoadingIndicator` behind one wrapper.
 * Under reduced or disabled motion, degrades to a static pill status badge instead of disappearing.
 * 中文：封装 Material 3 Expressive `LoadingIndicator` 的进度指示器；减弱或关闭动效时降级为静态状态胶囊。
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun StatusProgressIndicator(label: String, modifier: Modifier = Modifier) {
    if (!AppTheme.reducedMotion) {
        LoadingIndicator(
            modifier = modifier.semantics { contentDescription = label },
        )
    } else {
        Surface(
            modifier = modifier,
            shape = AppPillShape,
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = AppSpacing.cardGap, vertical = AppSpacing.titleGap),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(AppSpacing.titleGap),
            ) {
                Icon(
                    imageVector = pendingBadgeIcon,
                    contentDescription = null,
                    modifier = Modifier.size(AppSpacing.inlineIcon),
                )
                Text(label, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

private val pendingBadgeIcon = ImageVector.Builder(
    name = "PendingReadback",
    defaultWidth = 20.dp,
    defaultHeight = 20.dp,
    viewportWidth = 24f,
    viewportHeight = 24f,
).apply {
    path(
        stroke = SolidColor(Color.Black),
        strokeLineWidth = 2f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
    ) {
        moveTo(6f, 4f); lineTo(18f, 4f)
        moveTo(6f, 20f); lineTo(18f, 20f)
        moveTo(8f, 4f); lineTo(8f, 8f); lineTo(12f, 12f); lineTo(8f, 16f); lineTo(8f, 20f)
        moveTo(16f, 4f); lineTo(16f, 8f); lineTo(12f, 12f); lineTo(16f, 16f); lineTo(16f, 20f)
    }
}.build()
