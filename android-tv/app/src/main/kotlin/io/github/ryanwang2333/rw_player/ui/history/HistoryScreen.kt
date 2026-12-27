package io.github.ryanwang2333.rw_player.ui.history

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import io.github.ryanwang2333.rw_player.data.WatchProgressRecord
import io.github.ryanwang2333.rw_player.ui.components.RwBadgeTone
import io.github.ryanwang2333.rw_player.ui.components.RwMetaBadge
import io.github.ryanwang2333.rw_player.ui.components.RwTvButton
import io.github.ryanwang2333.rw_player.ui.components.RwTvButtonStyle
import io.github.ryanwang2333.rw_player.ui.components.RwTvChip
import io.github.ryanwang2333.rw_player.ui.components.RwTvConfirmDialog
import io.github.ryanwang2333.rw_player.ui.components.RwTvListRowSurface
import io.github.ryanwang2333.rw_player.ui.focus.ProvideRwTvPivotScroll
import io.github.ryanwang2333.rw_player.ui.focus.rwHorizontalBoundary
import io.github.ryanwang2333.rw_player.ui.player.formatPlayerTime
import io.github.ryanwang2333.rw_player.ui.theme.RwTvColors
import io.github.ryanwang2333.rw_player.ui.theme.RwTvRadii
import io.github.ryanwang2333.rw_player.ui.theme.tabularTextStyle

private enum class HistoryFilter(val label: String) {
    ALL("全部"),
    IN_PROGRESS("未看完"),
    COMPLETED("已看完"),
}

@Composable
fun HistoryScreen(
    progressMap: Map<String, WatchProgressRecord>,
    focusSignal: Int,
    onExitLeft: (FocusRequester?) -> Unit,
    onResumePlay: (WatchProgressRecord) -> Unit,
    onRemoveRecord: (String) -> Unit,
    onClearHistory: () -> Unit,
) {
    var filter by remember { mutableStateOf(HistoryFilter.ALL) }
    var showClearConfirm by remember { mutableStateOf(false) }

    val sortedAll = remember(progressMap) {
        progressMap.values.sortedByDescending { it.updatedAtMs }
    }
    val filtered = remember(sortedAll, filter) {
        when (filter) {
            HistoryFilter.ALL -> sortedAll
            HistoryFilter.IN_PROGRESS -> sortedAll.filter { !it.isCompleted }
            HistoryFilter.COMPLETED -> sortedAll.filter { it.isCompleted }
        }
    }

    val filterRequesters = remember { HistoryFilter.entries.associateWith { FocusRequester() } }
    val clearBtnFocus = remember { FocusRequester() }
    val itemRequesters = remember(filtered.size) { List(filtered.size) { FocusRequester() } }

    LaunchedEffect(focusSignal) {
        if (focusSignal <= 0) return@LaunchedEffect
        withFrameNanos { }
        withFrameNanos { }
        val first = itemRequesters.firstOrNull() ?: filterRequesters.getValue(filter)
        runCatching { first.requestFocus() }
    }

    val activeFilterFocus = filterRequesters.getValue(filter)

    ProvideRwTvPivotScroll {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(RwTvColors.Background)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 32.dp, vertical = 22.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "观看历史",
                    color = RwTvColors.OnSurface,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                RwMetaBadge(text = sortedAll.size.toString(), tone = RwBadgeTone.NEUTRAL)
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .focusGroup(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HistoryFilter.entries.forEachIndexed { idx, f ->
                    val req = filterRequesters.getValue(f)
                    RwTvChip(
                        label = f.label,
                        selected = filter == f,
                        modifier = Modifier
                            .focusRequester(req)
                            .focusProperties {
                                up = FocusRequester.Cancel
                                down = itemRequesters.firstOrNull() ?: FocusRequester.Cancel
                            }
                            .rwHorizontalBoundary(
                                isFirst = idx == 0,
                                isLast = idx == HistoryFilter.entries.lastIndex && sortedAll.isEmpty(),
                                onExitLeft = { onExitLeft(req) },
                            ),
                        onClick = { filter = f },
                    )
                }
                if (sortedAll.isNotEmpty()) {
                    Box(modifier = Modifier.weight(1f))
                    RwTvButton(
                        label = "清空历史",
                        style = RwTvButtonStyle.DESTRUCTIVE,
                        modifier = Modifier
                            .focusRequester(clearBtnFocus)
                            .focusProperties {
                                up = FocusRequester.Cancel
                                down = itemRequesters.firstOrNull() ?: FocusRequester.Cancel
                            }
                            .rwHorizontalBoundary(isFirst = false, isLast = true),
                        onClick = { showClearConfirm = true },
                    )
                }
            }

            if (filtered.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(200.dp)
                        .clip(RoundedCornerShape(RwTvRadii.LG.dp))
                        .background(RwTvColors.SurfaceLow)
                        .border(1.dp, RwTvColors.RimBorder, RoundedCornerShape(RwTvRadii.LG.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "暂无观看记录，播放任意影视后将自动记录断点续播",
                        color = RwTvColors.TextMuted,
                        fontSize = 14.sp,
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    filtered.forEachIndexed { idx, rec ->
                        val req = itemRequesters[idx]
                        val upTarget = if (idx == 0) activeFilterFocus else itemRequesters[idx - 1]
                        val downTarget = if (idx < itemRequesters.lastIndex) itemRequesters[idx + 1] else FocusRequester.Cancel
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusGroup(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RwTvListRowSurface(
                                onClick = { onResumePlay(rec) },
                                shape = RoundedCornerShape(RwTvRadii.MD.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(64.dp)
                                    .focusRequester(req)
                                    .focusProperties {
                                        up = upTarget
                                        down = downTarget
                                    }
                                    .rwHorizontalBoundary(isFirst = true, isLast = false, onExitLeft = { onExitLeft(req) }),
                            ) {
                                Column(modifier = Modifier.fillMaxSize()) {
                                    Row(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        RwMetaBadge(
                                            text = if (rec.isCompleted) "已看完" else "续播",
                                            tone = if (rec.isCompleted) RwBadgeTone.ONLINE else RwBadgeTone.ACCENT,
                                        )
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(2.dp),
                                        ) {
                                            Text(
                                                text = rec.title.ifBlank { rec.normalizedPath.substringAfterLast('/') },
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            val subLine = buildList {
                                                if (rec.subtitle.isNotBlank()) add(rec.subtitle)
                                                if (!rec.isCompleted && rec.remainingMinutes > 0) {
                                                    add("剩余 ${rec.remainingMinutes} 分钟")
                                                }
                                                add(formatRelativeTime(rec.updatedAtMs))
                                            }.joinToString(" · ")
                                            Text(
                                                text = subLine,
                                                fontSize = 11.5.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        Box(
                                            modifier = Modifier.width(126.dp),
                                            contentAlignment = Alignment.CenterEnd,
                                        ) {
                                            val posText = formatPlayerTime(rec.positionMs)
                                            val durText = if (rec.durationMs > 0L) formatPlayerTime(rec.durationMs) else "—"
                                            Text(
                                                text = "$posText / $durText",
                                                fontSize = 12.sp,
                                                style = tabularTextStyle(FontWeight.Normal),
                                            )
                                        }
                                    }
                                    if (rec.durationMs > 0L) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(3.dp)
                                                .background(Color.White.copy(alpha = 0.08f)),
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth(rec.ratio.coerceIn(0.02f, 1f))
                                                    .fillMaxHeight()
                                                    .background(
                                                        if (rec.isCompleted) RwTvColors.StatusOnline else RwTvColors.Primary,
                                                    ),
                                            )
                                        }
                                    }
                                }
                            }
                            RwTvButton(
                                label = "移除",
                                style = RwTvButtonStyle.SECONDARY,
                                modifier = Modifier
                                    .focusProperties {
                                        up = upTarget
                                        down = downTarget
                                    }
                                    .rwHorizontalBoundary(isFirst = false, isLast = true),
                                onClick = { onRemoveRecord(rec.normalizedPath) },
                            )
                        }
                    }
                }
            }
        }
    }

    if (showClearConfirm) {
        RwTvConfirmDialog(
            title = "清空观看历史",
            message = "将清除本机全部播放进度与续播记录（不会影响 OpenList 连接或收藏夹）。",
            confirmLabel = "确认清空",
            onConfirm = {
                showClearConfirm = false
                onClearHistory()
            },
            onCancel = { showClearConfirm = false },
        )
    }
}

private fun formatRelativeTime(epochMs: Long): String {
    if (epochMs <= 0L) return "刚刚"
    val diffSec = ((System.currentTimeMillis() - epochMs) / 1000L).coerceAtLeast(0L)
    return when {
        diffSec < 60L -> "刚刚"
        diffSec < 3600L -> "${diffSec / 60L} 分钟前"
        diffSec < 86400L -> "${diffSec / 3600L} 小时前"
        else -> "${diffSec / 86400L} 天前"
    }
}
