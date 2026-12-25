package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.RankChangeEvent
import com.example.domain.RankProgress
import com.example.domain.RankTier
import com.example.domain.TimeFormatter
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.NeonGreen
import com.example.ui.theme.SignalRed

/**
 * Custom geometric Esports Rank Crest (shield + faceted diamond core)
 * matching Valorant / Liên Quân visual energy without external image assets.
 */
@Composable
fun RankEmblem(
    tier: RankTier,
    isUnranked: Boolean = false,
    size: Dp = 44.dp,
    modifier: Modifier = Modifier,
) {
    val primary = if (isUnranked) Color(0xFF64748B) else Color(tier.colorHex)
    val secondary = if (isUnranked) Color(0xFF334155) else Color(tier.secondaryHex)

    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val cx = w / 2f
        val cy = h / 2f

        // Outer shield path
        val shield = Path().apply {
            moveTo(cx, h * 0.06f)
            lineTo(w * 0.90f, h * 0.24f)
            lineTo(w * 0.80f, h * 0.72f)
            lineTo(cx, h * 0.95f)
            lineTo(w * 0.20f, h * 0.72f)
            lineTo(w * 0.10f, h * 0.24f)
            close()
        }

        drawPath(
            path = shield,
            brush = Brush.verticalGradient(
                listOf(primary.copy(alpha = 0.34f), secondary.copy(alpha = 0.55f))
            ),
        )
        drawPath(
            path = shield,
            color = primary,
            style = Stroke(width = w * 0.065f),
        )

        // Inner faceted diamond / crown motif by tier
        val diamond = Path().apply {
            moveTo(cx, h * 0.24f)
            lineTo(w * 0.70f, cy)
            lineTo(cx, h * 0.76f)
            lineTo(w * 0.30f, cy)
            close()
        }
        drawPath(
            path = diamond,
            brush = Brush.linearGradient(
                colors = listOf(primary, secondary),
                start = Offset(cx, h * 0.24f),
                end = Offset(cx, h * 0.76f),
            ),
        )

        // Extra wings/chevrons for higher ranks (Diamond, Master, Challenger)
        if (!isUnranked && tier.ordinal >= RankTier.DIAMOND.ordinal) {
            val wingPath = Path().apply {
                moveTo(w * 0.05f, h * 0.34f)
                lineTo(w * 0.22f, h * 0.22f)
                moveTo(w * 0.95f, h * 0.34f)
                lineTo(w * 0.78f, h * 0.22f)
            }
            drawPath(
                path = wingPath,
                color = primary,
                style = Stroke(width = w * 0.055f, cap = StrokeCap.Round),
            )
        }
        if (!isUnranked && tier == RankTier.CHALLENGER) {
            drawCircle(
                color = Color(0xFFFFD166),
                radius = w * 0.11f,
                center = Offset(cx, cy),
            )
        }
    }
}

/**
 * Ultra-slim Rank + RR XP strip on the main TimerScreen so the user always sees
 * their rank climb & latest +/- RR change without sacrificing camera space.
 */
@Composable
fun TimerRankPill(
    rank: RankProgress,
    lastChange: RankChangeEvent?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tierColor = if (rank.isUnranked) MaterialTheme.colorScheme.onSurfaceVariant else Color(rank.tier.colorHex)

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("timer_rank_pill"),
        shape = RoundedCornerShape(11.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
        border = BorderStroke(0.9.dp, tierColor.copy(alpha = 0.50f)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 9.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RankEmblem(tier = rank.tier, isUnranked = rank.isUnranked, size = 24.dp)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = rank.fullLabel,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                        ),
                        color = tierColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = rank.rrLabel,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.sp,
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                LinearProgressIndicator(
                    progress = { rank.tierProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(3.dp)),
                    color = tierColor,
                    trackColor = MaterialTheme.colorScheme.outline,
                )
            }
            if (lastChange != null && lastChange.deltaPoints != 0) {
                val up = lastChange.deltaPoints > 0
                val deltaColor = if (up) NeonGreen else SignalRed
                Surface(
                    color = deltaColor.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(6.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(1.dp),
                    ) {
                        Icon(
                            imageVector = if (up) Icons.Rounded.ArrowUpward else Icons.Rounded.ArrowDownward,
                            contentDescription = null,
                            tint = deltaColor,
                            modifier = Modifier.size(11.dp),
                        )
                        Text(
                            text = "${if (up) "+" else ""}${lastChange.deltaPoints}",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 10.sp,
                            ),
                            color = deltaColor,
                        )
                    }
                }
            } else {
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = "Xem bảng Rank",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

/**
 * Full hero Rank card + 7-tier Ladder (Đồng -> Thách Đấu) displayed on StatsScreen.
 */
@Composable
fun EsportsRankCard(
    rank: RankProgress,
    lastChange: RankChangeEvent?,
    modifier: Modifier = Modifier,
) {
    val tierColor = if (rank.isUnranked) MaterialTheme.colorScheme.onSurfaceVariant else Color(rank.tier.colorHex)
    val secondaryColor = if (rank.isUnranked) MaterialTheme.colorScheme.outline else Color(rank.tier.secondaryHex)

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("esports_rank_card"),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.2.dp, tierColor.copy(alpha = 0.55f)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            tierColor.copy(alpha = 0.14f),
                            secondaryColor.copy(alpha = 0.04f),
                        )
                    )
                )
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                RankEmblem(tier = rank.tier, isUnranked = rank.isUnranked, size = 62.dp)
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = "BẬC RANK • ANH KHÔI",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.8.sp,
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = rank.fullLabel,
                        style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.ExtraBold),
                        color = tierColor,
                    )
                    val ratingSubtitle = rank.ratingTimeMillis?.let {
                        val src = if (rank.usesAo5) "Ao5+PB" else "PB"
                        "Điểm $src: ${TimeFormatter.formatMillis(it)}s • ${rank.rrLabel}"
                    } ?: "Hoàn thành 1 lượt giải hợp lệ để nhận Rank đầu tiên!"
                    Text(
                        text = ratingSubtitle,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFamily),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                LinearProgressIndicator(
                    progress = { rank.tierProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp)),
                    color = tierColor,
                    trackColor = MaterialTheme.colorScheme.outline,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val nextHint = when {
                        rank.isUnranked -> "Mốc mở Bạc: < 60.000s"
                        rank.nextTier != null && rank.nextTierTargetMillis != null ->
                            "Lên ${rank.nextTier.displayName}: < ${TimeFormatter.formatMillis(rank.nextTierTargetMillis)}s"
                        else -> "Đỉnh cao nhất! Tích LP phá kỷ lục sâu hơn"
                    }
                    Text(
                        text = nextHint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (lastChange != null && lastChange.deltaPoints != 0) {
                        val up = lastChange.deltaPoints > 0
                        Text(
                            text = "Gần nhất: ${if (up) "+" else ""}${lastChange.deltaPoints} RR",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.Bold,
                            ),
                            color = if (up) NeonGreen else SignalRed,
                        )
                    }
                }
            }

            // 7-tier Rank Ladder strip (Đồng -> Thách Đấu)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                RankTier.entries.forEach { t ->
                    val isCurrent = !rank.isUnranked && t == rank.tier
                    val isUnlocked = !rank.isUnranked && t.ordinal <= rank.tier.ordinal
                    val c = Color(t.colorHex)
                    Surface(
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(8.dp),
                        color = when {
                            isCurrent -> c.copy(alpha = 0.24f)
                            isUnlocked -> c.copy(alpha = 0.08f)
                            else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                        },
                        border = BorderStroke(
                            width = if (isCurrent) 1.5.dp else 0.6.dp,
                            color = if (isCurrent) c else MaterialTheme.colorScheme.outline,
                        ),
                    ) {
                        Column(
                            modifier = Modifier.padding(vertical = 5.dp, horizontal = 2.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            if (isUnlocked) {
                                RankEmblem(tier = t, isUnranked = false, size = 18.dp)
                            } else {
                                Icon(
                                    Icons.Rounded.Lock,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                            Text(
                                text = t.shortName,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 8.sp,
                                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                                ),
                                color = if (isUnlocked) c else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}
