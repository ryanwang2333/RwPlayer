package io.github.ryanwang2333.rw_player.ui.components

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Text
import io.github.ryanwang2333.rw_player.ui.focus.LocalRwTvRowNav
import kotlinx.coroutines.launch

/**
 * 编辑态按键语义（纯 Kotlin，便于 JVM 单元测试覆盖）。
 */
enum class TvEditKey {
    BACK,
    ESCAPE,
    DIRECTION_UP,
    DIRECTION_DOWN,
    ENTER,
    DPAD_CENTER,
    OTHER,
}

/**
 * 编辑态下按键处理动作。
 */
enum class TvEditKeyAction {
    NONE,
    EXIT_STAY,
    EXIT_MOVE_UP,
    EXIT_MOVE_DOWN,
    EXIT_CONFIRM,
}

/**
 * 编辑态退出策略（纯 Kotlin）：
 * 明确区分「方向键直切相邻行（禁止回焦自身防绿→蓝闪变）」与「原地退出（焦点归还自身外层浏览态）」。
 */
data class TvEditExitPlan(
    val shouldExit: Boolean,
    val returnFocusToSelf: Boolean,
    val moveDirection: Int, // -1 = Up, +1 = Down, 0 = Stay
)

/**
 * 纯函数：判定编辑态下的按键是否需要退出编辑态及退出后移焦方向。
 */
fun resolveTvEditKeyAction(
    key: TvEditKey,
    isKeyDown: Boolean,
): TvEditKeyAction {
    if (!isKeyDown) return TvEditKeyAction.NONE
    return when (key) {
        TvEditKey.BACK, TvEditKey.ESCAPE -> TvEditKeyAction.EXIT_STAY
        TvEditKey.DIRECTION_UP -> TvEditKeyAction.EXIT_MOVE_UP
        TvEditKey.DIRECTION_DOWN -> TvEditKeyAction.EXIT_MOVE_DOWN
        TvEditKey.ENTER, TvEditKey.DPAD_CENTER -> TvEditKeyAction.EXIT_CONFIRM
        TvEditKey.OTHER -> TvEditKeyAction.NONE
    }
}

/**
 * 纯函数：给出无闪焦退出计划。
 */
fun planTvEditExit(action: TvEditKeyAction): TvEditExitPlan = when (action) {
    TvEditKeyAction.EXIT_MOVE_UP -> TvEditExitPlan(
        shouldExit = true,
        returnFocusToSelf = false,
        moveDirection = -1,
    )
    TvEditKeyAction.EXIT_MOVE_DOWN -> TvEditExitPlan(
        shouldExit = true,
        returnFocusToSelf = false,
        moveDirection = 1,
    )
    TvEditKeyAction.EXIT_STAY, TvEditKeyAction.EXIT_CONFIRM -> TvEditExitPlan(
        shouldExit = true,
        returnFocusToSelf = true,
        moveDirection = 0,
    )
    TvEditKeyAction.NONE -> TvEditExitPlan(
        shouldExit = false,
        returnFocusToSelf = false,
        moveDirection = 0,
    )
}

private fun Key.toTvEditKey(): TvEditKey = when (this) {
    Key.Back -> TvEditKey.BACK
    Key.Escape -> TvEditKey.ESCAPE
    Key.DirectionUp -> TvEditKey.DIRECTION_UP
    Key.DirectionDown -> TvEditKey.DIRECTION_DOWN
    Key.Enter, Key.NumPadEnter -> TvEditKey.ENTER
    Key.DirectionCenter -> TvEditKey.DPAD_CENTER
    else -> TvEditKey.OTHER
}

/**
 * 首页双击返回防误退状态机（纯 Kotlin，默认 2000ms 时间窗）。
 */
class DoubleBackExitTracker(
    val windowMs: Long = DEFAULT_WINDOW_MS,
) {
    companion object {
        const val DEFAULT_WINDOW_MS = 2_000L
    }

    enum class Result {
        SHOW_PROMPT,
        EXIT,
    }

    private var lastBackTimestampMs: Long? = null

    fun onBackPressed(nowMs: Long): Result {
        val prev = lastBackTimestampMs
        return if (prev != null && nowMs >= prev && (nowMs - prev) <= windowMs) {
            lastBackTimestampMs = null
            Result.EXIT
        } else {
            lastBackTimestampMs = nowMs
            Result.SHOW_PROMPT
        }
    }

    fun reset() {
        lastBackTimestampMs = null
    }
}

private val DefaultFieldBg = Color(0xFF1A2232)
private val DefaultFieldFocusedBg = Color(0xFF202B40)
private val DefaultFieldEditingBg = Color(0xFF0F172A)
private val DefaultFieldBorder = Color(0xFF253046)
private val DefaultFocusAccent = Color(0xFF38BDF8)
private val DefaultEditAccent = Color(0xFF34D399)
private val DefaultTextPrimary = Color(0xFFF1F5F9)
private val DefaultTextSecondary = Color(0xFF94A3B8)
private val DefaultPlaceholder = Color(0xFF475569)
private val DefaultToastBg = Color(0xE6141A26)

/**
 * 定型版纯遥控器两段式防锁死 TV 输入框：
 * - 修复 Bug A（进入编辑态首按钮闪烁）：外层焦点容器节点**常驻不卸载**；
 *   先挂载 `BasicTextField` 并等待其真正获取焦点后，再关闭外层锚点 `canFocus`，杜绝 1 帧焦点真空期。
 * - 修复 Bug B（按 ↑ / ↓ 离开编辑态先绿变蓝再切走）：区分退出路径——
 *   方向键离场时**严禁回焦自身**，直接同步切换至相邻行槽位 `FocusRequester`（来自 `LocalRwTvRowNav`）；
 *   只有 `Back`/`Escape`/`Enter`/`ImeAction.Done` 才原地回焦外层浏览态。
 * - 修复光标不可见：显式高对比度亮色 `SolidColor` 光标画笔，获焦后才拉起输入法。
 */
@Composable
fun RwTvTextField(
    label: String,
    value: String,
    placeholder: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    isPassword: Boolean = false,
    focusAccent: Color = DefaultFocusAccent,
    upTarget: FocusRequester? = null,
    downTarget: FocusRequester? = null,
    onEditingChange: (Boolean) -> Unit = {},
) {
    val rowNav = LocalRwTvRowNav.current
    val outerFocusRequester = remember(rowNav?.rowId) { rowNav?.self ?: FocusRequester() }
    val resolvedUp = upTarget ?: rowNav?.up
    val resolvedDown = downTarget ?: rowNav?.down

    val inputFocusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()

    var isEditing by remember { mutableStateOf(false) }
    var outerFocused by remember { mutableStateOf(false) }
    var inputFocused by remember { mutableStateOf(false) }
    var suppressEnterUpUntilMs by remember { mutableLongStateOf(0L) }
    var lastExitPlanReturnToSelf by remember { mutableStateOf(false) }

    fun enterEditing() {
        if (isEditing) return
        if (SystemClock.elapsedRealtime() < suppressEnterUpUntilMs) return
        lastExitPlanReturnToSelf = false
        isEditing = true
    }

    fun exitEditing(plan: TvEditExitPlan, fromConfirmKey: Boolean = false) {
        if (!isEditing) return
        if (fromConfirmKey) {
            suppressEnterUpUntilMs = SystemClock.elapsedRealtime() + 300L
        }
        keyboardController?.hide()
        lastExitPlanReturnToSelf = plan.returnFocusToSelf

        if (!plan.returnFocusToSelf && plan.moveDirection != 0) {
            // 方向键直切相邻行：绝不回焦自身，防止绿 -> 蓝闪烁
            val target = if (plan.moveDirection < 0) resolvedUp else resolvedDown
            if (target != null && target !== FocusRequester.Default) {
                runCatching { target.requestFocus() }
                isEditing = false
            } else {
                // 无显式相邻槽位时先释放编辑态，下一帧直接 moveFocus
                isEditing = false
                scope.launch {
                    withFrameNanos { }
                    val dir = if (plan.moveDirection < 0) FocusDirection.Up else FocusDirection.Down
                    runCatching { focusManager.moveFocus(dir) }
                }
            }
        } else {
            // 原地退出：立即将焦点归还自身外层常驻容器（此时节点仍在树上）
            isEditing = false
            scope.launch {
                withFrameNanos { }
                runCatching { outerFocusRequester.requestFocus() }
            }
        }
    }

    // 编辑态挂载后，等待 BasicTextField 就绪再移交焦点并唤起软键盘
    LaunchedEffect(isEditing) {
        onEditingChange(isEditing)
        if (isEditing) {
            withFrameNanos { }
            runCatching { inputFocusRequester.requestFocus() }
            withFrameNanos { }
            keyboardController?.show()
        } else {
            inputFocused = false
            keyboardController?.hide()
            if (lastExitPlanReturnToSelf) {
                lastExitPlanReturnToSelf = false
                withFrameNanos { }
                runCatching { outerFocusRequester.requestFocus() }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            onEditingChange(false)
        }
    }

    BackHandler(enabled = isEditing) {
        exitEditing(planTvEditExit(TvEditKeyAction.EXIT_STAY))
    }

    val visualBorderColor = when {
        isEditing -> DefaultEditAccent
        outerFocused -> focusAccent
        else -> DefaultFieldBorder
    }
    val visualBgColor = when {
        isEditing -> DefaultFieldEditingBg
        outerFocused -> DefaultFieldFocusedBg
        else -> DefaultFieldBg
    }
    val displayValue = if (isPassword && value.isNotEmpty()) {
        "•".repeat(value.length.coerceAtMost(24))
    } else {
        value
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                color = if (isEditing) DefaultEditAccent else DefaultTextSecondary,
                fontSize = 11.sp,
            )
            val statusBadge = when {
                isEditing -> "编辑中"
                outerFocused -> "确定编辑"
                else -> ""
            }
            if (statusBadge.isNotEmpty()) {
                Text(
                    text = statusBadge,
                    color = if (isEditing) DefaultEditAccent else focusAccent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        // 外层容器常驻不卸载，彻底根治切换 isEditing 时的焦点真空闪跳
        val shape = RoundedCornerShape(8.dp)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    val s = if (outerFocused && !isEditing) 1.008f else 1f
                    scaleX = s
                    scaleY = s
                }
                .clip(shape)
                .background(visualBgColor)
                .border(
                    width = if (isEditing || outerFocused) 2.dp else 1.dp,
                    color = visualBorderColor,
                    shape = shape,
                ),
        ) {
            // 常驻浏览态焦点锚点：仅当内部输入框真正获焦后才让出焦点资格（零真空帧）
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .focusRequester(outerFocusRequester)
                    .focusProperties {
                        canFocus = !(isEditing && inputFocused)
                        up = resolvedUp ?: FocusRequester.Cancel
                        down = resolvedDown ?: FocusRequester.Cancel
                        left = FocusRequester.Cancel
                        right = FocusRequester.Cancel
                    }
                    .onFocusChanged { outerFocused = it.isFocused }
                    .onPreviewKeyEvent { keyEvent ->
                        if (isEditing) return@onPreviewKeyEvent false
                        if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (keyEvent.key) {
                            Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                                enterEditing()
                                true
                            }
                            else -> false
                        }
                    }
                    .focusable(),
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                if (!isEditing) {
                    Text(
                        text = displayValue.ifEmpty { placeholder },
                        color = if (displayValue.isEmpty()) DefaultPlaceholder else DefaultTextPrimary,
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    if (value.isEmpty()) {
                        Text(
                            text = placeholder,
                            color = DefaultPlaceholder,
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        value = value,
                        onValueChange = onValueChange,
                        singleLine = true,
                        visualTransformation = if (isPassword) {
                            PasswordVisualTransformation()
                        } else {
                            VisualTransformation.None
                        },
                        textStyle = TextStyle(
                            color = DefaultTextPrimary,
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                        ),
                        // 高对比度亮色常亮光标画笔
                        cursorBrush = SolidColor(Color(0xFF6EE7B7)),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                exitEditing(
                                    planTvEditExit(TvEditKeyAction.EXIT_CONFIRM),
                                    fromConfirmKey = true,
                                )
                            },
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(inputFocusRequester)
                            .onFocusChanged { inputFocused = it.isFocused }
                            .onPreviewKeyEvent { keyEvent ->
                                val action = resolveTvEditKeyAction(
                                    key = keyEvent.key.toTvEditKey(),
                                    isKeyDown = keyEvent.type == KeyEventType.KeyDown,
                                )
                                val plan = planTvEditExit(action)
                                if (plan.shouldExit) {
                                    exitEditing(
                                        plan = plan,
                                        fromConfirmKey = action == TvEditKeyAction.EXIT_CONFIRM,
                                    )
                                    true
                                } else {
                                    false
                                }
                            },
                    )
                }
            }
        }
    }
}

/**
 * 统一规范化 TV 操作按钮（基于 `androidx.tv:tv-material:1.1.0`）。
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun RwTvActionButton(
    label: String,
    accent: Color = DefaultFocusAccent,
    enabled: Boolean = true,
    selected: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        colors = ButtonDefaults.colors(
            containerColor = if (selected) accent.copy(alpha = 0.22f) else Color(0xFF1A2232),
            contentColor = if (selected) Color.White else DefaultTextPrimary,
            focusedContainerColor = accent,
            focusedContentColor = Color(0xFF04111D),
        ),
        border = ButtonDefaults.border(
            border = Border(
                border = BorderStroke(
                    width = if (selected) 1.5.dp else 1.dp,
                    color = if (selected) accent else accent.copy(alpha = 0.50f),
                ),
            ),
            focusedBorder = Border(border = BorderStroke(2.5.dp, Color.White)),
        ),
        scale = ButtonDefaults.scale(focusedScale = 1.05f),
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * 暗黑影院风底部浮动提示胶囊（替代不稳定的系统 Toast，严格不抢占焦点）。
 */
@Composable
fun RwFloatingHintPill(
    visible: Boolean,
    message: String = "再按一次返回键退出 RwPlayer",
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + slideInVertically { it / 2 },
        exit = fadeOut() + slideOutVertically { it / 2 },
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(DefaultToastBg)
                .border(
                    width = 1.dp,
                    color = DefaultFocusAccent.copy(alpha = 0.65f),
                    shape = RoundedCornerShape(999.dp),
                )
                .padding(horizontal = 22.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(DefaultFocusAccent)
                    .padding(4.dp),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = message,
                color = DefaultTextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}
