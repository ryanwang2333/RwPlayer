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
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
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

enum class TvEditKey {
    BACK,
    ESCAPE,
    DIRECTION_UP,
    DIRECTION_DOWN,
    ENTER,
    DPAD_CENTER,
    OTHER,
}

enum class TvEditKeyAction {
    NONE,
    EXIT_STAY,
    EXIT_MOVE_UP,
    EXIT_MOVE_DOWN,
    EXIT_CONFIRM,
}

data class TvEditExitPlan(
    val shouldExit: Boolean,
    val returnFocusToSelf: Boolean,
    val moveDirection: Int,
)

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

fun planTvEditExit(action: TvEditKeyAction): TvEditExitPlan = when (action) {
    TvEditKeyAction.EXIT_MOVE_UP -> TvEditExitPlan(true, returnFocusToSelf = false, moveDirection = -1)
    TvEditKeyAction.EXIT_MOVE_DOWN -> TvEditExitPlan(true, returnFocusToSelf = false, moveDirection = 1)
    TvEditKeyAction.EXIT_STAY, TvEditKeyAction.EXIT_CONFIRM -> TvEditExitPlan(true, returnFocusToSelf = true, moveDirection = 0)
    TvEditKeyAction.NONE -> TvEditExitPlan(false, returnFocusToSelf = false, moveDirection = 0)
}

/**
 * 纯函数：当整个输入框子树失去焦点（`!subtreeHasFocus`）时，无条件强制清除编辑态，
 * 彻底杜绝「编辑态绿框」与「其他栏位蓝框」同时残留。
 */
fun resolveEditingOnSubtreeFocusChange(
    currentlyEditing: Boolean,
    subtreeHasFocus: Boolean,
): Boolean = if (!subtreeHasFocus) false else currentlyEditing

private fun Key.toTvEditKey(): TvEditKey = when (this) {
    Key.Back -> TvEditKey.BACK
    Key.Escape -> TvEditKey.ESCAPE
    Key.DirectionUp -> TvEditKey.DIRECTION_UP
    Key.DirectionDown -> TvEditKey.DIRECTION_DOWN
    Key.Enter, Key.NumPadEnter -> TvEditKey.ENTER
    Key.DirectionCenter -> TvEditKey.DPAD_CENTER
    else -> TvEditKey.OTHER
}

class DoubleBackExitTracker(
    val windowMs: Long = DEFAULT_WINDOW_MS,
) {
    companion object {
        const val DEFAULT_WINDOW_MS = 2_000L
    }

    enum class Result { SHOW_PROMPT, EXIT }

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
private val DefaultToastBg = Color(0xE6141A26)

/**
 * 极简定型版纯遥控器两段式 TV 输入框（Step 2.1）：
 * - 零右上角提示文字、零示例占位符，仅凭边框色与亮色光标区分状态；
 * - 根容器监听 `onFocusChanged`：一旦 `!state.hasFocus`，立刻强制复位 `isEditing = false`，
 *   彻底根治「焦点切走后原栏位残留绿框」；
 * - 进入编辑态自动将光标置于文本末尾（便于 `https://` 预填直接续写或退格修改）。
 */
@Composable
fun RwTvTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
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
    var fieldValue by remember {
        mutableStateOf(TextFieldValue(text = value, selection = TextRange(value.length)))
    }

    LaunchedEffect(value) {
        if (fieldValue.text != value) {
            fieldValue = TextFieldValue(
                text = value,
                selection = TextRange(value.length),
            )
        }
    }

    fun enterEditing() {
        if (isEditing) return
        if (SystemClock.elapsedRealtime() < suppressEnterUpUntilMs) return
        fieldValue = TextFieldValue(text = value, selection = TextRange(value.length))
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
        inputFocused = false
        isEditing = false

        if (!plan.returnFocusToSelf && plan.moveDirection != 0) {
            val target = if (plan.moveDirection < 0) resolvedUp else resolvedDown
            if (target != null && target !== FocusRequester.Default) {
                runCatching { target.requestFocus() }
            } else {
                scope.launch {
                    withFrameNanos { }
                    val dir = if (plan.moveDirection < 0) FocusDirection.Up else FocusDirection.Down
                    runCatching { focusManager.moveFocus(dir) }
                }
            }
        } else if (plan.returnFocusToSelf) {
            scope.launch {
                withFrameNanos { }
                runCatching { outerFocusRequester.requestFocus() }
            }
        }
    }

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
        onDispose { onEditingChange(false) }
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

    // 根容器监听整个子树焦点：一旦焦点离开本输入框（含切到其他字段），无条件立即复位编辑态
    Column(
        modifier = modifier
            .fillMaxWidth()
            .onFocusChanged { focusState ->
                val nextEditing = resolveEditingOnSubtreeFocusChange(isEditing, focusState.hasFocus)
                if (!nextEditing && isEditing) {
                    isEditing = false
                    inputFocused = false
                    lastExitPlanReturnToSelf = false
                    keyboardController?.hide()
                }
            },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = label,
            color = if (isEditing) DefaultEditAccent else DefaultTextSecondary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )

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
            // 常驻焦点锚点，消除切换编辑态时的焦点真空闪烁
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
                    .padding(horizontal = 14.dp, vertical = 11.dp),
            ) {
                if (!isEditing) {
                    Text(
                        text = if (displayValue.isNotEmpty()) displayValue else placeholder,
                        color = if (displayValue.isEmpty()) Color(0xFF475569) else DefaultTextPrimary,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    BasicTextField(
                        value = fieldValue,
                        onValueChange = { next ->
                            fieldValue = next
                            if (next.text != value) {
                                onValueChange(next.text)
                            }
                        },
                        singleLine = true,
                        visualTransformation = if (isPassword) {
                            PasswordVisualTransformation()
                        } else {
                            VisualTransformation.None
                        },
                        textStyle = TextStyle(
                            color = DefaultTextPrimary,
                            fontSize = 14.sp,
                        ),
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
