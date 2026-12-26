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
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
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
private val DefaultFieldEditingBg = Color(0xFF0F172A)
private val DefaultFieldBorder = Color(0xFF253046)
private val DefaultFocusAccent = Color(0xFF38BDF8)
private val DefaultEditAccent = Color(0xFF34D399)
private val DefaultTextPrimary = Color(0xFFF1F5F9)
private val DefaultTextSecondary = Color(0xFF94A3B8)
private val DefaultPlaceholder = Color(0xFF475569)
private val DefaultToastBg = Color(0xE6141A26)

/**
 * 纯遥控器两段式防锁死 TV 输入框：
 * - 浏览态（默认）：外层为 `androidx.tv.material3.Surface`，不挂载 `BasicTextField`，
 *   遥控器 ↑↓←→ 可自由移出，彻底根治焦点锁死；
 * - 编辑态：聚焦外层按确定键进入，内部 `BasicTextField` 自动聚焦并唤起输入法；
 * - 退出编辑态：拦截 `Back` / `Escape` / `↑` / `↓` / `Enter` / `DPAD_CENTER` 与 `ImeAction.Done`，
 *   隐藏软键盘并将焦点安全归还外层容器；按 `↑` / `↓` 还会顺滑移动到相邻控件。
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun RwTvTextField(
    label: String,
    value: String,
    placeholder: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    focusAccent: Color = DefaultFocusAccent,
    onEditingChange: (Boolean) -> Unit = {},
) {
    val outerFocusRequester = remember { FocusRequester() }
    val inputFocusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()

    var isEditing by remember { mutableStateOf(false) }
    var outerFocused by remember { mutableStateOf(false) }
    var wasEditing by remember { mutableStateOf(false) }
    var pendingMoveDirection by remember { mutableStateOf<FocusDirection?>(null) }
    // 防止在编辑态按 Enter/DPAD_CENTER 退出时，紧随其后的 KeyUp 误触发外层 Surface onClick 再次进入编辑态
    var suppressClickUntilMs by remember { mutableLongStateOf(0L) }

    fun exitEditing(moveDirection: FocusDirection? = null, fromConfirmKey: Boolean = false) {
        if (!isEditing) return
        if (fromConfirmKey) {
            suppressClickUntilMs = SystemClock.elapsedRealtime() + 300L
        }
        pendingMoveDirection = moveDirection
        keyboardController?.hide()
        isEditing = false
    }

    LaunchedEffect(isEditing) {
        onEditingChange(isEditing)
        if (isEditing) {
            wasEditing = true
            withFrameNanos { }
            runCatching { inputFocusRequester.requestFocus() }
            keyboardController?.show()
        } else if (wasEditing) {
            wasEditing = false
            keyboardController?.hide()
            withFrameNanos { }
            runCatching { outerFocusRequester.requestFocus() }
            val nextDir = pendingMoveDirection
            pendingMoveDirection = null
            if (nextDir != null) {
                withFrameNanos { }
                runCatching { focusManager.moveFocus(nextDir) }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            onEditingChange(false)
        }
    }

    BackHandler(enabled = isEditing) {
        exitEditing(moveDirection = null, fromConfirmKey = false)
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
            val hint = when {
                isEditing -> "编辑中 · ↑/↓/返回 退出"
                outerFocused -> "按确定键编辑"
                else -> ""
            }
            if (hint.isNotEmpty()) {
                Text(
                    text = hint,
                    color = if (isEditing) DefaultEditAccent else focusAccent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        if (!isEditing) {
            Surface(
                onClick = {
                    if (SystemClock.elapsedRealtime() >= suppressClickUntilMs) {
                        isEditing = true
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(outerFocusRequester)
                    .onFocusChanged { outerFocused = it.isFocused },
                shape = ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(8.dp)),
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = DefaultFieldBg,
                    focusedContainerColor = Color(0xFF202B40),
                    contentColor = DefaultTextPrimary,
                    focusedContentColor = DefaultTextPrimary,
                ),
                border = ClickableSurfaceDefaults.border(
                    border = Border(border = BorderStroke(1.dp, DefaultFieldBorder)),
                    focusedBorder = Border(border = BorderStroke(2.dp, focusAccent)),
                ),
                scale = ClickableSurfaceDefaults.scale(focusedScale = 1.01f),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Text(
                        text = value.ifEmpty { placeholder },
                        color = if (value.isEmpty()) DefaultPlaceholder else DefaultTextPrimary,
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(DefaultFieldEditingBg)
                    .border(
                        width = 2.dp,
                        color = DefaultEditAccent,
                        shape = RoundedCornerShape(8.dp),
                    )
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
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
                    textStyle = TextStyle(
                        color = DefaultTextPrimary,
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace,
                    ),
                    cursorBrush = SolidColor(DefaultEditAccent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(
                        onDone = { exitEditing(moveDirection = null, fromConfirmKey = true) },
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(inputFocusRequester)
                        .onPreviewKeyEvent { keyEvent ->
                            val action = resolveTvEditKeyAction(
                                key = keyEvent.key.toTvEditKey(),
                                isKeyDown = keyEvent.type == KeyEventType.KeyDown,
                            )
                            when (action) {
                                TvEditKeyAction.EXIT_STAY -> {
                                    exitEditing(moveDirection = null, fromConfirmKey = false)
                                    true
                                }
                                TvEditKeyAction.EXIT_MOVE_UP -> {
                                    exitEditing(
                                        moveDirection = FocusDirection.Up,
                                        fromConfirmKey = false,
                                    )
                                    true
                                }
                                TvEditKeyAction.EXIT_MOVE_DOWN -> {
                                    exitEditing(
                                        moveDirection = FocusDirection.Down,
                                        fromConfirmKey = false,
                                    )
                                    true
                                }
                                TvEditKeyAction.EXIT_CONFIRM -> {
                                    scope.launch {
                                        exitEditing(moveDirection = null, fromConfirmKey = true)
                                    }
                                    true
                                }
                                TvEditKeyAction.NONE -> false
                            }
                        },
                )
            }
        }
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
