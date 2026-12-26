package io.github.ryanwang2333.rw_player.ui.components

import android.content.Context
import android.graphics.Color as AndroidColor
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.SystemClock
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import io.github.ryanwang2333.rw_player.ui.focus.LocalRwTvRowNav
import io.github.ryanwang2333.rw_player.ui.focus.rwHorizontalBoundary
import io.github.ryanwang2333.rw_player.ui.theme.RwTvColors
import kotlinx.coroutines.launch

/**
 * 弹窗输入草稿状态（纯 Kotlin，便于 JVM 单元测试）。
 */
data class ModalEditDraft(
    val original: String,
    val draft: String,
    val cursorIndex: Int,
)

fun createModalEditDraft(value: String): ModalEditDraft = ModalEditDraft(
    original = value,
    draft = value,
    cursorIndex = value.length,
)

fun resolveModalEditCommit(draft: ModalEditDraft, confirmed: Boolean): String =
    if (confirmed) draft.draft else draft.original

/**
 * 过滤弹窗刚打开瞬间的残留确认键事件（避免打开即关闭）。
 */
fun shouldIgnoreModalConfirmKey(
    openedAtMs: Long,
    nowMs: Long,
    guardMs: Long = 350L,
): Boolean = nowMs >= openedAtMs && (nowMs - openedAtMs) < guardMs

/**
 * 密码浏览态掩码格式化。
 */
fun formatMaskedPassword(
    value: String,
    isPassword: Boolean,
    maxDots: Int = 24,
): String = if (isPassword && value.isNotEmpty()) {
    "•".repeat(value.length.coerceAtMost(maxDots))
} else {
    value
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

private val DefaultFieldBg = RwTvColors.SurfaceLow
private val DefaultFieldFocusedBg = RwTvColors.SurfaceHigh
private val DefaultFieldBorder = RwTvColors.RimBorder
private val DefaultDialogBg = RwTvColors.SurfaceLow
private val DefaultFocusAccent = RwTvColors.Primary
private val DefaultConfirmAccent = RwTvColors.StatusOnline
private val DefaultTextPrimary = RwTvColors.OnSurface
private val DefaultTextSecondary = RwTvColors.OnSurfaceVariant
private val DefaultToastBg = Color(0xEB191B23)

/**
 * Android TV 标准极简输入组件（Step 2.2）：
 * - 行内始终是纯展示可聚焦 `Surface`（无绿框、无右侧提示文字、无占位示例），
 *   彻底根治滚动容器内动态焦点交接导致的闪焦、残框与锁死；
 * - 按确定键打开独立 `Dialog`，内嵌原生 Android `EditText`，完美兼容遥控器软键盘与实体键盘，
 *   打开时自动聚焦并将光标定位到末尾；关闭后稳定归还原行焦点。
 */
@OptIn(ExperimentalTvMaterial3Api::class)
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
    onExitLeft: (() -> Unit)? = null,
    onEditingChange: (Boolean) -> Unit = {},
) {
    val rowNav = LocalRwTvRowNav.current
    val outerFocusRequester = remember(rowNav?.rowId) { rowNav?.self ?: FocusRequester() }
    val resolvedUp = upTarget ?: rowNav?.up
    val resolvedDown = downTarget ?: rowNav?.down
    val scope = rememberCoroutineScope()

    var showDialog by remember { mutableStateOf(false) }
    var dialogOpenedAtMs by remember { mutableLongStateOf(0L) }
    var suppressReopenUntilMs by remember { mutableLongStateOf(0L) }

    fun openDialog() {
        val now = SystemClock.elapsedRealtime()
        if (now < suppressReopenUntilMs || showDialog) return
        dialogOpenedAtMs = now
        showDialog = true
        onEditingChange(true)
    }

    fun closeDialogAndRestoreFocus() {
        suppressReopenUntilMs = SystemClock.elapsedRealtime() + 320L
        showDialog = false
        onEditingChange(false)
        scope.launch {
            withFrameNanos { }
            withFrameNanos { }
            runCatching { outerFocusRequester.requestFocus() }
        }
    }

    DisposableEffect(Unit) {
        onDispose { onEditingChange(false) }
    }

    val displayValue = formatMaskedPassword(value, isPassword)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = label,
            color = DefaultTextSecondary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )

        Surface(
            onClick = { openDialog() },
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(outerFocusRequester)
                .focusProperties {
                    up = resolvedUp ?: FocusRequester.Cancel
                    down = resolvedDown ?: FocusRequester.Cancel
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
                },
            shape = ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(10.dp)),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = DefaultFieldBg,
                focusedContainerColor = DefaultFieldFocusedBg,
                contentColor = DefaultTextPrimary,
                focusedContentColor = Color.White,
            ),
            border = ClickableSurfaceDefaults.border(
                border = Border(border = BorderStroke(1.dp, DefaultFieldBorder)),
                focusedBorder = Border(border = BorderStroke(2.dp, focusAccent)),
            ),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.008f),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                Text(
                    text = if (displayValue.isNotEmpty()) displayValue else placeholder,
                    color = if (displayValue.isEmpty()) RwTvColors.TextMuted else DefaultTextPrimary,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }

    if (showDialog) {
        TvNativeEditDialog(
            title = label,
            initialValue = value,
            isPassword = isPassword,
            openedAtMs = dialogOpenedAtMs,
            onConfirm = { newText ->
                if (newText != value) {
                    onValueChange(newText)
                }
                closeDialogAndRestoreFocus()
            },
            onCancel = {
                closeDialogAndRestoreFocus()
            },
        )
    }
}

@Composable
private fun TvNativeEditDialog(
    title: String,
    initialValue: String,
    isPassword: Boolean,
    openedAtMs: Long,
    onConfirm: (String) -> Unit,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current
    val initialDraft = remember(initialValue) { createModalEditDraft(initialValue) }
    var draftText by remember { mutableStateOf(initialDraft.draft) }
    var editTextRef by remember { mutableStateOf<EditText?>(null) }
    val confirmBtnFocus = remember { FocusRequester() }
    val cancelBtnFocus = remember { FocusRequester() }

    fun hideKeyboard() {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        val target = editTextRef ?: return
        imm?.hideSoftInputFromWindow(target.windowToken, 0)
    }

    fun confirmAndClose() {
        val finalText = editTextRef?.text?.toString() ?: draftText
        hideKeyboard()
        onConfirm(resolveModalEditCommit(initialDraft.copy(draft = finalText), confirmed = true))
    }

    fun cancelAndClose() {
        hideKeyboard()
        onCancel()
    }

    Dialog(
        onDismissRequest = { cancelAndClose() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0x9905070B))
                .padding(top = 86.dp, start = 48.dp, end = 48.dp),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier
                    .width(640.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(DefaultDialogBg)
                    .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(14.dp))
                    .padding(horizontal = 26.dp, vertical = 22.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    text = title,
                    color = DefaultTextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                )

                AndroidView(
                    modifier = Modifier.fillMaxWidth(),
                    factory = { ctx ->
                        val dp = { value: Float ->
                            TypedValue.applyDimension(
                                TypedValue.COMPLEX_UNIT_DIP,
                                value,
                                ctx.resources.displayMetrics,
                            ).toInt()
                        }
                        val bgDrawable = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = dp(10f).toFloat()
                            setColor(AndroidColor.parseColor("#FF1D1F27"))
                            setStroke(dp(2f), AndroidColor.parseColor("#FFB4C5FF"))
                        }
                        EditText(ctx).apply {
                            isSingleLine = true
                            maxLines = 1
                            gravity = Gravity.CENTER_VERTICAL
                            background = bgDrawable
                            setTextColor(AndroidColor.parseColor("#FFE1E2ED"))
                            setHintTextColor(AndroidColor.parseColor("#FF8D90A0"))
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
                            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
                            inputType = if (isPassword) {
                                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                            } else if (title.contains("地址")) {
                                InputType.TYPE_CLASS_TEXT or
                                    InputType.TYPE_TEXT_VARIATION_URI or
                                    InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                            } else {
                                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                            }
                            isFocusable = true
                            isFocusableInTouchMode = true

                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                textCursorDrawable = GradientDrawable().apply {
                                    shape = GradientDrawable.RECTANGLE
                                    setSize(dp(2f).coerceAtLeast(2), dp(22f))
                                    setColor(AndroidColor.parseColor("#FF6EE7B7"))
                                }
                            }

                            setText(initialDraft.draft)
                            setSelection(initialDraft.cursorIndex.coerceIn(0, text.length))

                            addTextChangedListener(object : TextWatcher {
                                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                                override fun afterTextChanged(s: Editable?) {
                                    draftText = s?.toString().orEmpty()
                                }
                            })

                            setOnEditorActionListener { _, actionId, _ ->
                                if (actionId == EditorInfo.IME_ACTION_DONE ||
                                    actionId == EditorInfo.IME_ACTION_GO ||
                                    actionId == EditorInfo.IME_ACTION_SEND
                                ) {
                                    if (!shouldIgnoreModalConfirmKey(openedAtMs, SystemClock.elapsedRealtime())) {
                                        confirmAndClose()
                                    }
                                    true
                                } else {
                                    false
                                }
                            }

                            setOnKeyListener { _, keyCode, event ->
                                if (event.action == KeyEvent.ACTION_DOWN) {
                                    when (keyCode) {
                                        KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                                            if (!shouldIgnoreModalConfirmKey(openedAtMs, SystemClock.elapsedRealtime())) {
                                                confirmAndClose()
                                            }
                                            true
                                        }
                                        KeyEvent.KEYCODE_DPAD_DOWN -> {
                                            runCatching { confirmBtnFocus.requestFocus() }
                                            true
                                        }
                                        KeyEvent.KEYCODE_ESCAPE -> {
                                            cancelAndClose()
                                            true
                                        }
                                        else -> false
                                    }
                                } else {
                                    false
                                }
                            }

                            editTextRef = this
                            post {
                                requestFocus()
                                setSelection(text.length)
                                val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                                imm?.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
                            }
                        }
                    },
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusGroup()
                        .onPreviewKeyEvent { ev ->
                            if (ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionUp) {
                                editTextRef?.post {
                                    editTextRef?.requestFocus()
                                    editTextRef?.let { et -> et.setSelection(et.text.length) }
                                }
                                true
                            } else {
                                false
                            }
                        },
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RwTvActionButton(
                        label = "确定",
                        accent = DefaultConfirmAccent,
                        modifier = Modifier
                            .focusRequester(confirmBtnFocus)
                            .rwHorizontalBoundary(isFirst = true, isLast = false),
                        onClick = { confirmAndClose() },
                    )
                    RwTvActionButton(
                        label = "取消",
                        accent = DefaultTextSecondary,
                        modifier = Modifier
                            .focusRequester(cancelBtnFocus)
                            .rwHorizontalBoundary(isFirst = false, isLast = true),
                        onClick = { cancelAndClose() },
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
        shape = ButtonDefaults.shape(shape = RoundedCornerShape(999.dp)),
        colors = ButtonDefaults.colors(
            containerColor = if (selected) accent.copy(alpha = 0.22f) else RwTvColors.SurfaceHigh,
            contentColor = if (selected) Color.White else DefaultTextPrimary,
            focusedContainerColor = accent,
            focusedContentColor = RwTvColors.SurfaceLowest,
        ),
        border = ButtonDefaults.border(
            border = Border(
                border = BorderStroke(
                    width = if (selected) 1.5.dp else 1.dp,
                    color = if (selected) accent else RwTvColors.RimBorderStrong,
                ),
            ),
            focusedBorder = Border(border = BorderStroke(2.dp, Color.White)),
        ),
        scale = ButtonDefaults.scale(focusedScale = 1.04f),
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
