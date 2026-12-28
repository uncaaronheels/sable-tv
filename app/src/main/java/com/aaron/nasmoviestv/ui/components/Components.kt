package com.aaron.nasmoviestv.ui.components

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import android.view.View
import android.graphics.Typeface
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Switch
import androidx.tv.material3.SwitchDefaults
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import com.aaron.nasmoviestv.ui.theme.LocalAppColors
import com.aaron.nasmoviestv.ui.theme.gradientFor

/** Opens the long-press menu with the remote's MENU / ≡ button too (and OK-hold via onLongClick). */
fun Modifier.onMenuKey(action: (() -> Unit)?): Modifier = if (action == null) this else onPreviewKeyEvent { e ->
    if (e.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_MENU && e.nativeKeyEvent.action == KeyEvent.ACTION_UP) { action(); true } else false
}

/** Focusable card with the 10-foot focus treatment: scale up, accent border, brighter surface. */
@Composable
fun TvCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    radius: Dp = 14.dp,
    focusedScale: Float = 1.06f,
    content: @Composable () -> Unit,
) {
    val c = LocalAppColors.current
    val shape = RoundedCornerShape(radius)
    Surface(
        onClick = onClick, onLongClick = onLongClick, modifier = modifier.onMenuKey(onLongClick),
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(containerColor = c.card, contentColor = Color.White, focusedContainerColor = androidx.compose.ui.graphics.lerp(c.card, c.focus, 0.14f), focusedContentColor = Color.White, pressedContainerColor = androidx.compose.ui.graphics.lerp(c.card, c.focus, 0.22f), pressedContentColor = Color.White),
        scale = ClickableSurfaceDefaults.scale(focusedScale = focusedScale),
        glow = ClickableSurfaceDefaults.glow(focusedGlow = androidx.tv.material3.Glow(c.focus.copy(alpha = 0.40f), 14.dp)),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, c.cardStroke), shape = shape),
            focusedBorder = Border(BorderStroke(2.dp, c.focus), shape = shape),
        ),
    ) { content() }
}

@Composable
fun PillButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, primary: Boolean = false, tint: Color? = null) {
    val c = LocalAppColors.current
    Button(
        onClick = onClick, modifier = modifier,
        colors = ButtonDefaults.colors(
            containerColor = if (primary) c.focus else c.card,
            contentColor = if (primary) c.onFocus else (tint ?: Color.White),
            focusedContainerColor = c.focus, focusedContentColor = c.onFocus,
        ),
        scale = ButtonDefaults.scale(focusedScale = 1.08f),
        glow = ButtonDefaults.glow(focusedGlow = androidx.tv.material3.Glow(c.accent.copy(alpha = 0.6f), 12.dp)),
    ) {
        if (icon != null) { Icon(icon, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)) }
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

/** Hint to show in an empty field. Never "OK to type" — empty fields stay blank. */
private fun tvFieldHint(placeholder: String): String {
    val t = placeholder.trim()
    if (t.isEmpty()) return ""
    if (t.equals("OK to type", ignoreCase = true)) return ""
    if (t.equals("Press OK to type", ignoreCase = true)) return ""
    return placeholder
}

/** Always-on EditText so the Shield IME / Gboard / `adb input text` have a real editor.
 *  Arrows only move focus and never open the keyboard. OK / Center shows the IME. */

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun View.findComposeHost(): View? {
    var v: View? = this
    while (v != null) {
        if (v.javaClass.name == "androidx.compose.ui.platform.AndroidComposeView") return v
        v = v.parent as? View
    }
    return null
}

/** End Compose's IME session so IMM can serve the EditText.
 *  AndroidComposeView is internal, so this uses reflection only. */
private fun releaseComposeIme(et: EditText) {
    val host = et.findComposeHost() ?: return
    try {
        val svc = host.javaClass.methods.firstOrNull { it.name == "getTextInputService" && it.parameterCount == 0 }?.invoke(host)
        svc?.javaClass?.methods?.firstOrNull { it.name == "stopInput" && it.parameterCount == 0 }?.invoke(svc)
        svc?.javaClass?.methods?.firstOrNull { it.name == "hideSoftwareKeyboard" && it.parameterCount == 0 }?.invoke(svc)
        val kb = host.javaClass.methods.firstOrNull { it.name == "getSoftwareKeyboardController" && it.parameterCount == 0 }?.invoke(host)
        kb?.javaClass?.methods?.firstOrNull { it.name == "hide" && it.parameterCount == 0 }?.invoke(kb)
    } catch (_: Throwable) { }
}

/** Bind IMM to [et]. When [releaseCompose] is true, end Compose's text session first. */
private fun bindImeToEditText(
    et: EditText,
    imm: InputMethodManager,
    releaseCompose: Boolean,
) {
    if (releaseCompose) releaseComposeIme(et)
    et.requestFocusFromTouch()
    imm.restartInput(et)
    imm.showSoftInput(et, InputMethodManager.SHOW_FORCED)
    val activity = et.context.findActivity()
    if (activity != null) {
        WindowInsetsControllerCompat(activity.window, et).show(WindowInsetsCompat.Type.ime())
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
@Suppress("DEPRECATION")
fun TvTextField(
    value: String, onValueChange: (String) -> Unit, label: String, modifier: Modifier = Modifier,
    password: Boolean = false, keyboard: KeyboardType = KeyboardType.Text, placeholder: String = "", onDone: (() -> Unit)? = null,
    focusRequester: FocusRequester? = null, autoFocus: Boolean = false,
) {
    val c = LocalAppColors.current
    val density = LocalDensity.current
    val ownedRequester = remember { FocusRequester() }
    val requester = focusRequester ?: ownedRequester
    var focused by remember { mutableStateOf(false) }
    val onChangeState = rememberUpdatedState(onValueChange)
    val onDoneState = rememberUpdatedState(onDone)
    val hint = tvFieldHint(placeholder)
    val valueState = rememberUpdatedState(value)
    val etRef = remember { arrayOfNulls<EditText>(1) }
    val imeOpen = remember { booleanArrayOf(false) }
    val backConsumedIme = remember { booleanArrayOf(false) }
    var wrapperCanFocus by remember { mutableStateOf(focusRequester != null || autoFocus) }
    val shape = RoundedCornerShape(10.dp)
    val bringIntoViewRequester = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    val imeBottom = WindowInsets.ime.getBottom(density)
    fun imm(et: EditText) = et.context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
    fun hideIme(et: EditText) {
        imeOpen[0] = false
        et.showSoftInputOnFocus = false
        et.isCursorVisible = false
        imm(et).hideSoftInputFromWindow(et.windowToken, 0)
    }
    fun showIme(et: EditText) {
        // Arrows never call this. showSoftInputOnFocus stays false until OK so
        // D-pad focus does not pop the keyboard.
        imeOpen[0] = true
        et.showSoftInputOnFocus = true
        et.isCursorVisible = true
        et.isFocusable = true
        et.isFocusableInTouchMode = true
        // 1. Touch-initiated focus is what IMM uses to pick mServedView.
        et.requestFocusFromTouch()
        val imm = imm(et)
        // 2. Rebind the InputConnection to this EditText, not AndroidComposeView.
        imm.restartInput(et)
        // Scroll this field into the remaining viewport BEFORE/as the IME
        // resizes the window. User/Password/M3U sit under the keyboard;
        // if LazyColumn disposes them, focus jumps back to the first control.
        scope.launch {
            runCatching { bringIntoViewRequester.bringIntoView() }
            et.post {
                et.requestRectangleOnScreen(
                    android.graphics.Rect(0, 0, et.width.coerceAtLeast(1), et.height.coerceAtLeast(1)),
                    false,
                )
                // 3+4. SHOW_FORCED and WindowInsetsControllerCompat.show(ime()).
                bindImeToEditText(et, imm, releaseCompose = false)
                // 5. Only if Compose is still the IME served view, drop its
                // session. Never on arrows. Reflection is swallowed.
                if (!imm.isActive(et)) {
                    bindImeToEditText(et, imm, releaseCompose = true)
                }
            }
        }
    }

    // After adjustResize, bring the field into view again and restore
    // EditText focus if the first form control stole it.
    LaunchedEffect(imeBottom) {
        if (!imeOpen[0]) return@LaunchedEffect
        if (imeBottom <= 0) return@LaunchedEffect
        runCatching { bringIntoViewRequester.bringIntoView() }
        etRef[0]?.let { et ->
            if (!et.hasFocus()) et.requestFocusFromTouch()
        }
    }

    LaunchedEffect(autoFocus) {
        if (autoFocus) {
            kotlinx.coroutines.delay(80)
            runCatching { requester.requestFocus() }
            etRef[0]?.requestFocus()
        }
    }

    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = c.muted)
        Spacer(Modifier.height(6.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .bringIntoViewRequester(bringIntoViewRequester)
                .clip(shape)
                .background(if (focused) Color.White.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.07f))
                .border(if (focused) 3.dp else 1.dp, if (focused) c.accent else c.cardStroke, shape)
                // One-shot Compose target so firstFocus()/autoFocus can land here, then
                // immediately hand off to the EditText and drop canFocus so Left/Right
                // cannot bounce back from the EditText onto this wrapper.
                .then(
                    if (focusRequester != null || autoFocus) {
                        Modifier
                            .focusRequester(requester)
                            .focusProperties { canFocus = wrapperCanFocus }
                            .focusTarget()
                            .onFocusChanged { st ->
                                if (st.isFocused) {
                                    etRef[0]?.requestFocus()
                                    wrapperCanFocus = false
                                }
                            }
                    } else Modifier
                )
        ) {
            val padH = with(density) { 16.dp.roundToPx() }
            val padV = with(density) { 12.dp.roundToPx() }
            val textColor = Color.White.toArgb()
            val hintColor = c.dim.toArgb()
            val cursorColor = c.accent.toArgb()
            // Prevent Compose from claiming the IME InputConnection for this
            // AndroidView. The EditText must be IMM's served view after OK.
            InterceptPlatformTextInput(
                interceptor = PlatformTextInputInterceptor { _, _ -> awaitCancellation() },
            ) {
            AndroidView(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                factory = { ctx ->
                    EditText(ctx).apply {
                        etRef[0] = this
                        setPadding(padH, padV, padH, padV)
                        setTextColor(textColor)
                        setHintTextColor(hintColor)
                        setBackgroundColor(android.graphics.Color.TRANSPARENT)
                        textSize = 20f
                        typeface = Typeface.DEFAULT
                        isSingleLine = true
                        isCursorVisible = false
                        showSoftInputOnFocus = false
                        imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
                        includeFontPadding = false
                        maxLines = 1
                        setText(valueState.value)
                        this.hint = hint
                        highlightColor = cursorColor and 0x40FFFFFF
                        isFocusable = true
                        isFocusableInTouchMode = true
                        inputType = when {
                            password -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                            keyboard == KeyboardType.Uri -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
                            keyboard == KeyboardType.Number -> InputType.TYPE_CLASS_NUMBER
                            keyboard == KeyboardType.Email -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                            keyboard == KeyboardType.Password -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                            else -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_NORMAL
                        }
                        addTextChangedListener(object : android.text.TextWatcher {
                            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                            override fun afterTextChanged(s: android.text.Editable?) {
                                val next = s?.toString() ?: ""
                                if (next != valueState.value) onChangeState.value(next)
                            }
                        })
                        setOnFocusChangeListener { _, has ->
                            focused = has
                            if (!has) hideIme(this)
                        }
                        setOnEditorActionListener { _, actionId, _ ->
                            if (actionId == EditorInfo.IME_ACTION_DONE) {
                                hideIme(this)
                                onDoneState.value?.invoke()
                                true
                            } else false
                        }
                        setOnKeyListener { v, keyCode, event ->
                            val isArrow = keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN ||
                                keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                            val isOk = keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER ||
                                keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER
                            val isBack = keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE
                            if (event.action != KeyEvent.ACTION_DOWN) {
                                // Consume the matching UP only for keys we handled on DOWN.
                                if (isBack) {
                                    val handled = backConsumedIme[0]
                                    backConsumedIme[0] = false
                                    return@setOnKeyListener handled
                                }
                                if (isArrow && imeOpen[0]) return@setOnKeyListener false
                                return@setOnKeyListener isArrow || isOk
                            }
                            when (keyCode) {
                                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                                    if (event.repeatCount == 0) showIme(this)
                                    true
                                }
                                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> {
                                    // Only consume Back to hide an IME we opened. isAcceptingText
                                    // stays true while this EditText is IMM's served view even
                                    // after the keyboard is hidden, which would trap Back.
                                    val shown = imeOpen[0]
                                    if (shown) hideIme(this)
                                    backConsumedIme[0] = shown
                                    shown
                                }
                                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
                                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                                    // While the IME is up, let the on-screen keyboard use the arrows.
                                    if (imeOpen[0]) return@setOnKeyListener false
                                    hideIme(this)
                                    // Returning false lets EditText eat Left/Right as hidden-cursor
                                    // movement and traps the user in the field. Move focus instead.
                                    val dir = when (keyCode) {
                                        KeyEvent.KEYCODE_DPAD_UP -> View.FOCUS_UP
                                        KeyEvent.KEYCODE_DPAD_DOWN -> View.FOCUS_DOWN
                                        KeyEvent.KEYCODE_DPAD_LEFT -> View.FOCUS_LEFT
                                        else -> View.FOCUS_RIGHT
                                    }
                                    val next = v.focusSearch(dir)
                                    if (next != null && next !== v) next.requestFocus()
                                    true
                                }
                                else -> false
                            }
                        }
                        setOnClickListener { showIme(this) }
                    }
                },
                update = { et ->
                    etRef[0] = et
                    if (et.hint != hint) et.hint = hint
                    if (et.text.toString() != value) {
                        et.setText(value)
                        et.setSelection(value.length)
                    }
                },
            )
            }
        }
    }
}

@Composable
fun Poster(title: String, imageUrl: String?, modifier: Modifier = Modifier, progress: Float? = null, subtitle: String? = null) {
    Box(modifier.aspectRatio(2f / 3f).clip(RoundedCornerShape(12.dp)).background(gradientFor(title))) {
        if (imageUrl != null) AsyncImage(imageUrl, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Column(Modifier.align(Alignment.Center).padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 4, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.7f))
        }
        if (progress != null && progress > 0f) ProgressBar(progress, Modifier.align(Alignment.BottomCenter).padding(10.dp).fillMaxWidth())
    }
}

@Composable
fun ProgressBar(value: Float, modifier: Modifier = Modifier, color: Color = Color.White) {
    Box(modifier.height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = 0.18f))) {
        Box(Modifier.fillMaxWidth(value.coerceIn(0f, 1f)).height(4.dp).background(color))
    }
}

@Composable
fun ChannelLogo(name: String, url: String?, size: Dp = 44.dp, guideLogos: List<String> = emptyList()) {
    val candidates = remember(url, guideLogos) {
        (listOfNotNull(url?.trim()?.takeIf { it.isNotEmpty() }) + guideLogos).distinct()
    }
    var candidateIndex by remember(candidates) { mutableStateOf(0) }
    var logoLoaded by remember(candidates) { mutableStateOf(false) }
    val model = candidates.getOrNull(candidateIndex)
    Box(
        Modifier.size(size).clip(RoundedCornerShape(9.dp)).background(
            if (!logoLoaded) gradientFor(name)
            else Brush.linearGradient(listOf(Color.White.copy(alpha = 0.12f), Color.White.copy(alpha = 0.06f))),
        ),
        contentAlignment = Alignment.Center,
    ) {
        if (!logoLoaded) {
            Text(com.aaron.nasmoviestv.core.livetv.ChannelNames.initials(name), fontSize = (size.value / 2.8f).sp,
                color = Color.White, style = MaterialTheme.typography.labelLarge)
        }
        if (model != null) androidx.compose.runtime.key(model) {
            val attempt = candidateIndex
            AsyncImage(
                model, null, Modifier.fillMaxSize().padding(3.dp), contentScale = ContentScale.Fit,
                onSuccess = { if (candidateIndex == attempt) logoLoaded = true },
                onError = {
                    if (candidateIndex == attempt) {
                        logoLoaded = false
                        candidateIndex++
                    }
                },
            )
        }
    }
}

@Composable
fun LivePill() {
    Text("LIVE", Modifier.clip(RoundedCornerShape(4.dp)).background(LocalAppColors.current.live).padding(horizontal = 6.dp, vertical = 2.dp), fontSize = 11.sp, color = Color.White, style = MaterialTheme.typography.labelSmall)
}

/** Settings row: title + optional value, OK to act. */
@Composable
fun SettingRow(title: String, value: String? = null, modifier: Modifier = Modifier, icon: ImageVector? = null, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    val c = LocalAppColors.current
    TvCard(onClick, modifier.fillMaxWidth(), onLongClick = onLongClick, focusedScale = 1.02f) {
        Row(Modifier.padding(horizontal = 22.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) { Icon(icon, null, Modifier.size(24.dp)); Spacer(Modifier.width(16.dp)) }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                if (value != null) Text(value, style = MaterialTheme.typography.bodyMedium, color = c.muted, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
fun ToggleRow(title: String, checked: Boolean, subtitle: String? = null, onToggle: (Boolean) -> Unit) {
    val c = LocalAppColors.current
    TvCard({ onToggle(!checked) }, Modifier.fillMaxWidth(), focusedScale = 1.02f) {
        Row(Modifier.padding(horizontal = 22.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = c.muted)
            }
            Switch(checked = checked, onCheckedChange = null, colors = SwitchDefaults.colors(checkedTrackColor = c.accent))
        }
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.titleLarge, modifier = modifier.padding(top = 18.dp, bottom = 10.dp))
}

/** Modal panel styled like the iOS sheets. */
@Composable
fun AppDialog(
    onDismiss: () -> Unit,
    title: String? = null,
    width: Dp = 640.dp,
    dismissOnClickOutside: Boolean = true,
    inPlayer: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = LocalAppColors.current
    if (inPlayer) {
        // Keep playback panels inside the video window to avoid a second surface and dim layer.
        BackHandler(onBack = onDismiss)
        Box(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 18.dp), contentAlignment = Alignment.CenterEnd) {
            Column(Modifier.width(width.coerceAtMost(520.dp)).clip(RoundedCornerShape(16.dp))
                .background(c.bgBottom).border(1.dp, c.cardStroke, RoundedCornerShape(16.dp)).padding(22.dp)
                .focusProperties { onExit = { cancelFocusChange() } }.focusGroup(),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (title != null) Text(title, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                content()
            }
        }
        return
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(
        usePlatformDefaultWidth = false, dismissOnClickOutside = dismissOnClickOutside,
    )) {
        Column(
            Modifier.width(width).clip(RoundedCornerShape(22.dp))
                .background(Brush.verticalGradient(listOf(c.bgTop, c.bgBottom)))
                .border(1.dp, c.cardStroke, RoundedCornerShape(22.dp)).padding(28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (title != null) Text(title, style = MaterialTheme.typography.headlineSmall)
            content()
        }
    }
}

data class MenuOption(val label: String, val icon: ImageVector? = null, val tint: Color? = null, val action: () -> Unit)

/** The opening OK-hold can send repeat presses and its release to the new dialog window. */
internal class MenuConfirmKeys {
    private var pressedKey: Int? = null

    fun consume(keyCode: Int, action: Int, repeatCount: Int, canceled: Boolean): Boolean = when (action) {
        KeyEvent.ACTION_DOWN -> {
            if (repeatCount == 0) pressedKey = keyCode
            repeatCount != 0
        }
        KeyEvent.ACTION_UP -> {
            val hadMatchingDown = pressedKey == keyCode
            pressedKey = null
            !hadMatchingDown || canceled
        }
        else -> true
    }
}

/** The long-press menu (Record / Record Series / Favorite …). First option gets focus. */
@Composable
fun OptionsDialog(title: String, subtitle: String? = null, options: List<MenuOption>, inPlayer: Boolean = false, onDismiss: () -> Unit) {
    val first = remember { FocusRequester() }
    val confirm = remember { MenuConfirmKeys() }
    val content: @Composable ColumnScope.() -> Unit = {
        if (inPlayer) Text(title, style = MaterialTheme.typography.bodyMedium, color = LocalAppColors.current.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = LocalAppColors.current.muted, maxLines = if (inPlayer) 1 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis)
        LazyColumn(
            Modifier.heightIn(max = if (inPlayer) 354.dp else 480.dp)
                .onPreviewKeyEvent { event ->
                    val k = event.nativeKeyEvent
                    when (k.keyCode) {
                        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A ->
                            confirm.consume(k.keyCode, k.action, k.repeatCount, k.isCanceled)
                        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MENU -> true
                        else -> false
                    }
                }
                .focusProperties { onExit = { cancelFocusChange() } }
                .focusGroup(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            itemsIndexed(options) { i, o ->
                TvCard({ onDismiss(); o.action() }, Modifier.fillMaxWidth().let { if (i == 0) it.focusRequester(first) else it }, focusedScale = 1.03f) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = if (inPlayer) 11.dp else 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (o.icon != null) { Icon(o.icon, null, Modifier.size(24.dp), tint = o.tint ?: Color.White); Spacer(Modifier.width(14.dp)) }
                        Text(o.label, style = MaterialTheme.typography.titleMedium, color = Color.White)
                    }
                }
            }
        }
        LaunchedEffect(Unit) {
            repeat(5) {
                withFrameNanos { }
                if (runCatching { first.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
            }
        }
    }
    AppDialog(onDismiss, if (inPlayer) "Playback options" else title,
        width = if (inPlayer) 410.dp else 560.dp, dismissOnClickOutside = false, inPlayer = inPlayer, content = content)
}

@Composable
fun MessageDialog(title: String, message: String, onDismiss: () -> Unit) {
    val f = remember { FocusRequester() }
    AppDialog(onDismiss, title) {
        Text(message, style = MaterialTheme.typography.bodyLarge, color = LocalAppColors.current.muted)
        PillButton("OK", onDismiss, Modifier.focusRequester(f), primary = true)
    }
    LaunchedEffect(Unit) { runCatching { f.requestFocus() } }
}

@Composable
fun EmptyState(title: String, message: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Column(modifier.fillMaxWidth().padding(48.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = MaterialTheme.typography.headlineSmall)
        Text(message, style = MaterialTheme.typography.bodyLarge, color = LocalAppColors.current.muted)
        action?.invoke()
    }
}

/** An invisible focus target (keeps focus somewhere sensible while lists load). */
@Composable
fun FocusAnchor(requester: FocusRequester) = Box(Modifier.size(1.dp).focusRequester(requester).focusable())
