package com.btmy.wifi7hotspot.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.btmy.wifi7hotspot.ui.theme.AppSpacing
import com.btmy.wifi7hotspot.ui.theme.BrandShapes

/**
 * Shared tonal section card container used across Dashboard, Profiles, and Settings screens.
 * Uses G2 continuous corners ([BrandShapes.card]), flat tonal elevation, and tactile press motion.
 * 中文：控制台、配置与设置页共用的分组卡片容器，采用连续圆角、无阴影色阶层次与触感按压反馈。
 */
@Composable
fun SectionCard(
    modifier: Modifier = Modifier,
    title: String? = null,
    description: String? = null,
    onClick: () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit = {},
) {
    val tactile = rememberTactileCardState()
    Card(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .tactileCardMotion(tactile),
        shape = BrandShapes.card,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
        elevation = flatCardElevation(),
        interactionSource = tactile.interactionSource,
    ) {
        Column(Modifier.fillMaxWidth().padding(AppSpacing.card),
            verticalArrangement = Arrangement.spacedBy(AppSpacing.cardGap)) {
            title?.let {
                Text(
                    it,
                    modifier = Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            description?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            content()
        }
    }
}
