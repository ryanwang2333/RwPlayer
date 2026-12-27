package io.github.ryanwang2333.rw_player.ui.focus

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import io.github.ryanwang2333.rw_player.ui.theme.RwTvColors

/**
 * 纯 Kotlin 行级纵向拓扑模型（无 Compose 依赖，便于 JVM 单元测试）。
 * 按顺序注册行槽位 ID，按 ↑ / ↓ 严格在 row-1 / row+1 间单步移动，越界返回 null（不乱跳/不回绕）。
 */
class TvRowTopology(orderedRowIds: List<String>) {
    val rowIds: List<String> = orderedRowIds.distinct()
    private val indexMap: Map<String, Int> = rowIds.withIndex().associate { (i, id) -> id to i }

    fun indexOf(rowId: String): Int = indexMap[rowId] ?: -1

    fun prevRowId(rowId: String): String? {
        val idx = indexOf(rowId)
        return if (idx > 0) rowIds[idx - 1] else null
    }

    fun nextRowId(rowId: String): String? {
        val idx = indexOf(rowId)
        return if (idx in 0 until rowIds.lastIndex) rowIds[idx + 1] else null
    }

    fun firstRowId(): String? = rowIds.firstOrNull()
    fun lastRowId(): String? = rowIds.lastOrNull()
}

/**
 * 行内落焦策略（对标 JetStreamCompose / Wholphin）。
 */
enum class TvRowEntryPolicy {
    /** 每次从上/下行进入时一律落到第 1 个（或指定主）元素，适合按钮排与顶栏标签。 */
    FirstItem,

    /** 再次返回该行时恢复到上次持焦元素位置，适合片库横排与长列表。 */
    RestoreLast,
}

/**
 * 供行内子组件（如 RwTvTextField）直接查询上/下行 FocusRequester 的导航契约。
 */
data class RwTvRowNav(
    val rowId: String,
    val self: FocusRequester,
    val up: FocusRequester?,
    val down: FocusRequester?,
)

val LocalRwTvRowNav = compositionLocalOf<RwTvRowNav?> { null }

/**
 * 管理单个页面的行级 FocusRequester 映射表。
 */
class RwTvFocusColumnState(orderedRowIds: List<String>) {
    val topology = TvRowTopology(orderedRowIds)
    private val requesters: Map<String, FocusRequester> =
        topology.rowIds.associateWith { FocusRequester() }

    fun requesterFor(rowId: String): FocusRequester =
        requesters[rowId] ?: FocusRequester.Default

    fun upRequesterFor(rowId: String): FocusRequester? =
        topology.prevRowId(rowId)?.let { requesters[it] }

    fun downRequesterFor(rowId: String): FocusRequester? =
        topology.nextRowId(rowId)?.let { requesters[it] }

    fun navFor(rowId: String): RwTvRowNav = RwTvRowNav(
        rowId = rowId,
        self = requesterFor(rowId),
        up = upRequesterFor(rowId),
        down = downRequesterFor(rowId),
    )

    fun requestRow(rowId: String): Boolean =
        runCatching { requesterFor(rowId).requestFocus() }.isSuccess
}

@Composable
fun rememberRwTvFocusColumnState(vararg rowIds: String): RwTvFocusColumnState {
    val key = rowIds.toList()
    return remember(key) { RwTvFocusColumnState(key) }
}

/**
 * TV Pivot 舒适视线滚动规范：
 * 将当前获焦行稳定锚定在视口垂直约 28% 处，上下保留充足上下文预览。
 */
@OptIn(ExperimentalFoundationApi::class)
object RwTvPivotBringIntoViewSpec : BringIntoViewSpec {
    private const val PARENT_PIVOT_FRACTION = 0.28f
    private const val CHILD_PIVOT_FRACTION = 0.1f

    override fun calculateScrollDistance(
        offset: Float,
        size: Float,
        containerSize: Float,
    ): Float {
        if (containerSize <= 0f) return 0f
        val pivot = containerSize * PARENT_PIVOT_FRACTION
        val targetOffset = pivot - size * CHILD_PIVOT_FRACTION
        return if (kotlin.math.abs(offset - targetOffset) < 8f) {
            0f
        } else {
            offset - targetOffset
        }
    }
}

/**
 * 包裹主滚动容器，注入 TV Pivot 舒适视线滚动规范。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ProvideRwTvPivotScroll(content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalBringIntoViewSpec provides RwTvPivotBringIntoViewSpec,
        content = content,
    )
}

/**
 * 严格纵向行级拓扑容器（左对齐主轴）。
 */
@Composable
fun RwTvFocusColumn(
    state: RwTvFocusColumnState,
    modifier: Modifier = Modifier,
    verticalSpacing: Dp = 12.dp,
    content: @Composable ColumnScope.(RwTvFocusColumnState) -> Unit,
) {
    ProvideRwTvPivotScroll {
        Column(
            modifier = modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(verticalSpacing),
            horizontalAlignment = Alignment.Start,
        ) {
            content(state)
        }
    }
}

/**
 * 将单个槽位绑定到行级拓扑：注入 `LocalRwTvRowNav` 并显式锁定 `up` / `down`。
 */
@Composable
fun RwTvFocusSlot(
    columnState: RwTvFocusColumnState,
    rowId: String,
    modifier: Modifier = Modifier,
    content: @Composable (RwTvRowNav) -> Unit,
) {
    val nav = remember(columnState, rowId) { columnState.navFor(rowId) }
    CompositionLocalProvider(LocalRwTvRowNav provides nav) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .focusProperties {
                    up = nav.up ?: FocusRequester.Cancel
                    down = nav.down ?: FocusRequester.Cancel
                },
        ) {
            content(nav)
        }
    }
}

/**
 * 统一行内落焦容器（`focusGroup` + `FirstItem` / `RestoreLast` + 左右边界锁）。
 */
@Composable
fun RwTvFocusRow(
    rowNav: RwTvRowNav,
    modifier: Modifier = Modifier,
    policy: TvRowEntryPolicy = TvRowEntryPolicy.FirstItem,
    horizontalSpacing: Dp = 10.dp,
    verticalAlignment: Alignment.Vertical = Alignment.CenterVertically,
    content: @Composable RowScope.(primaryRequester: FocusRequester) -> Unit,
) {
    val firstItemRequester = remember(rowNav.rowId) { FocusRequester() }
    val rowModifier = modifier
        .fillMaxWidth()
        .focusGroup()
        .focusRequester(rowNav.self)
        .let { base ->
            when (policy) {
                TvRowEntryPolicy.FirstItem -> base.focusProperties {
                    up = rowNav.up ?: FocusRequester.Cancel
                    down = rowNav.down ?: FocusRequester.Cancel
                    onEnter = {
                        runCatching { firstItemRequester.requestFocus() }
                    }
                }
                TvRowEntryPolicy.RestoreLast -> base
                    .focusRestorer(fallback = firstItemRequester)
                    .focusProperties {
                        up = rowNav.up ?: FocusRequester.Cancel
                        down = rowNav.down ?: FocusRequester.Cancel
                    }
            }
        }

    Row(
        modifier = rowModifier,
        horizontalArrangement = Arrangement.spacedBy(horizontalSpacing),
        verticalAlignment = verticalAlignment,
    ) {
        content(firstItemRequester)
    }
}

/**
 * 显式锁定行首/行尾水平边界（行首按 ← 可触发 `onExitLeft`，否则原地吸收防串行）。
 */
fun Modifier.rwHorizontalBoundary(
    isFirst: Boolean,
    isLast: Boolean,
    onExitLeft: (() -> Unit)? = null,
): Modifier = this.onPreviewKeyEvent { ev ->
    if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
    when {
        isFirst && ev.key == Key.DirectionLeft -> {
            onExitLeft?.invoke()
            true
        }
        isLast && ev.key == Key.DirectionRight -> true
        else -> false
    }
}

private val InfoCardBg = RwTvColors.SurfaceLow
private val InfoCardFocusedBg = RwTvColors.SurfaceHigh
private val InfoCardBorder = RwTvColors.RimBorder
private val InfoCardFocusBorder = RwTvColors.Primary

/**
 * 零不可达只读信息卡片：
 * 支持纯遥控器获焦、平滑背景与白框过渡，以及按 ← 平滑退回左侧边栏（彻底消除左键焦点陷阱）。
 */
@Composable
fun RwTvInfoCard(
    title: String,
    rowNav: RwTvRowNav? = null,
    modifier: Modifier = Modifier,
    accentColor: Color = InfoCardFocusBorder,
    borderColor: Color = InfoCardBorder,
    onExitLeft: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    val animatedBg by animateColorAsState(
        targetValue = if (focused) InfoCardFocusedBg else InfoCardBg,
        animationSpec = tween(durationMillis = 140),
        label = "infoCardBg",
    )
    val animatedBorder by animateColorAsState(
        targetValue = if (focused) Color.White else borderColor,
        animationSpec = tween(durationMillis = 140),
        label = "infoCardBorder",
    )
    val titleColor by animateColorAsState(
        targetValue = if (focused) Color.White else accentColor,
        animationSpec = tween(durationMillis = 140),
        label = "infoCardTitle",
    )

    val focusMod = modifier
        .fillMaxWidth()
        .let { m -> if (rowNav != null) m.focusRequester(rowNav.self) else m }
        .focusProperties {
            if (rowNav != null) {
                up = rowNav.up ?: FocusRequester.Cancel
                down = rowNav.down ?: FocusRequester.Cancel
            }
            left = if (onExitLeft == null) FocusRequester.Cancel else FocusRequester.Default
            right = FocusRequester.Cancel
        }
        .onPreviewKeyEvent { ev ->
            if (onExitLeft != null && ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionLeft) {
                onExitLeft()
                true
            } else {
                false
            }
        }
        .onFocusChanged { focused = it.isFocused }
        .focusable()

    Box(
        modifier = focusMod
            .clip(shape)
            .background(animatedBg)
            .border(
                border = BorderStroke(
                    width = if (focused) 2.dp else 1.dp,
                    color = animatedBorder,
                ),
                shape = shape,
            )
            .padding(horizontal = 18.dp, vertical = 13.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            horizontalAlignment = Alignment.Start,
        ) {
            Text(
                text = title,
                color = titleColor,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
            content()
        }
    }
}
