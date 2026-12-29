package com.bpak.vpn.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.*

data class Palette(
    val background: Int, val surface: Int, val surfaceAlt: Int, val primary: Int,
    val primaryDark: Int, val accent: Int, val text: Int, val muted: Int,
    val danger: Int, val success: Int, val warning: Int, val divider: Int
)

object Theme {
    val LIGHT = Palette(
        background = Color.parseColor("#F4F6FB"), surface = Color.WHITE,
        surfaceAlt = Color.parseColor("#EDF1FA"), primary = Color.parseColor("#2C5FE8"),
        primaryDark = Color.parseColor("#1B3FA8"), accent = Color.parseColor("#0B9B8E"),
        text = Color.parseColor("#16202F"), muted = Color.parseColor("#63718A"),
        danger = Color.parseColor("#C4323B"), success = Color.parseColor("#16834A"),
        warning = Color.parseColor("#B57314"), divider = Color.parseColor("#DDE3EF")
    )
    val DARK = Palette(
        background = Color.parseColor("#0E1320"), surface = Color.parseColor("#182131"),
        surfaceAlt = Color.parseColor("#212D43"), primary = Color.parseColor("#6F9BFF"),
        primaryDark = Color.parseColor("#3F6BE0"), accent = Color.parseColor("#3ED3BE"),
        text = Color.parseColor("#EAF0FB"), muted = Color.parseColor("#9AA8C0"),
        danger = Color.parseColor("#FF7C84"), success = Color.parseColor("#5BD68D"),
        warning = Color.parseColor("#F2BB5B"), divider = Color.parseColor("#2B3850")
    )

    @Volatile var current: Palette = LIGHT

    fun resolve(context: Context): Palette {
        val settings = try { com.bpak.vpn.data.Container.settings } catch (e: Exception) { null }
        val dark = if (settings != null && settings.followSystemTheme) {
            (context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES
        } else settings?.darkTheme ?: false
        current = if (dark) DARK else LIGHT
        return current
    }
}

fun Context.dp(value: Int): Int = TypedValue.applyDimension(
    TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics
).toInt()

/** Respects both the in-app accessibility preference and Android's global animator scale. */
fun Context.uiMotionEnabled(): Boolean {
    val appReducedMotion = runCatching { com.bpak.vpn.data.Container.settings.reduceMotion }.getOrDefault(false)
    if (appReducedMotion) return false
    val systemScale = runCatching {
        android.provider.Settings.Global.getFloat(
            contentResolver,
            android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
            1f
        )
    }.getOrDefault(1f)
    return systemScale > 0f
}

fun View.animateScreenEntrance() {
    if (!context.uiMotionEnabled()) {
        alpha = 1f
        translationY = 0f
        return
    }
    alpha = 0f
    translationY = context.dp(8).toFloat()
    animate().cancel()
    animate().alpha(1f).translationY(0f)
        .setDuration(210L)
        .setInterpolator(DecelerateInterpolator(1.5f))
        .start()
}

fun View.installPressFeedback() {
    setOnTouchListener { touched, event ->
        if (touched.context.uiMotionEnabled()) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    touched.animate().cancel()
                    touched.animate().scaleX(0.975f).scaleY(0.975f)
                        .setDuration(80L).setInterpolator(DecelerateInterpolator()).start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> touched.animate().scaleX(1f).scaleY(1f)
                    .setDuration(190L).setInterpolator(OvershootInterpolator(1.25f)).start()
            }
        }
        false
    }
}

fun rounded(color: Int, radiusDp: Int = 12, stroke: Int? = null): GradientDrawable =
    GradientDrawable().apply {
        setColor(color)
        cornerRadius = (radiusDp * 3).toFloat()
        stroke?.let { setStroke(2, it) }
    }

fun Context.heading(text: String, size: Float = 22f): TextView = TextView(this).apply {
    this.text = text
    setTextColor(Theme.current.text)
    setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
    setTypeface(typeface, Typeface.BOLD)
}

fun Context.body(text: String, size: Float = 14f, muted: Boolean = false): TextView = TextView(this).apply {
    this.text = text
    setTextColor(if (muted) Theme.current.muted else Theme.current.text)
    setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
}

fun Context.label(text: String): TextView = body(text, 12f, true).apply {
    setTypeface(typeface, Typeface.BOLD)
}

fun Context.section(text: String): TextView = label(text.uppercase()).apply {
    setPadding(0, dp(16), 0, dp(6))
}

fun Context.card(): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    background = rounded(Theme.current.surface, 14)
    setPadding(dp(16), dp(14), dp(16), dp(14))
    elevation = dp(2).toFloat()
}

fun Context.row(vararg views: View): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
    views.forEach { addView(it) }
}

fun Context.primaryButton(text: String, onClick: () -> Unit): Button = Button(this).apply {
    this.text = text
    isAllCaps = false
    setTextColor(Color.WHITE)
    background = rounded(Theme.current.primary, 12)
    setPadding(dp(18), dp(8), dp(18), dp(8))
    setOnClickListener {
        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        onClick()
    }
    installPressFeedback()
}

fun Context.secondaryButton(text: String, onClick: () -> Unit): Button = Button(this).apply {
    this.text = text
    isAllCaps = false
    setTextColor(Theme.current.primary)
    background = rounded(Theme.current.surfaceAlt, 12)
    setPadding(dp(14), dp(6), dp(14), dp(6))
    setOnClickListener {
        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        onClick()
    }
    installPressFeedback()
}

fun Context.dangerButton(text: String, onClick: () -> Unit): Button = secondaryButton(text, onClick).apply {
    setTextColor(Theme.current.danger)
}

fun Context.input(hint: String, value: String = "", multiline: Boolean = false, secret: Boolean = false): EditText =
    EditText(this).apply {
        this.hint = hint
        setText(value)
        setTextColor(Theme.current.text)
        setHintTextColor(Theme.current.muted)
        background = rounded(Theme.current.surfaceAlt, 10)
        setPadding(dp(12), dp(10), dp(12), dp(10))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        if (multiline) {
            minLines = 4
            gravity = Gravity.TOP
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        } else if (secret) {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
    }

fun Context.toggle(text: String, checked: Boolean, onChange: (Boolean) -> Unit): LinearLayout {
    val p = Theme.current
    val container = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(8), 0, dp(8))
    }
    val caption = body(text, 14f).apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }
    val switch = Switch(this).apply {
        isChecked = checked
        setTextColor(p.text)
        setOnCheckedChangeListener { _, value -> onChange(value) }
    }
    container.addView(caption)
    container.addView(switch)
    return container
}

fun Context.spinner(options: List<String>, selected: Int, onSelect: (Int) -> Unit): Spinner = Spinner(this).apply {
    val adapter = object : ArrayAdapter<String>(this@spinner, android.R.layout.simple_spinner_item, options) {
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
            (super.getView(position, convertView, parent) as TextView).apply { setTextColor(Theme.current.text) }
        override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View =
            (super.getDropDownView(position, convertView, parent) as TextView).apply {
                setTextColor(Theme.current.text)
                setBackgroundColor(Theme.current.surface)
            }
    }
    adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
    this.adapter = adapter
    setSelection(selected.coerceIn(0, options.size - 1))
    onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
        override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) { onSelect(position) }
        override fun onNothingSelected(parent: AdapterView<*>?) {}
    }
}

fun Context.divider(): View = View(this).apply {
    background = rounded(Theme.current.divider, 0)
    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
        topMargin = dp(8); bottomMargin = dp(8)
    }
}

fun Context.screenContainer(): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    setPadding(dp(16), dp(8), dp(16), dp(24))
}

fun Context.scrollable(content: View): ScrollView = ScrollView(this).apply {
    isFillViewport = true
    addView(content, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
}

fun Context.badge(text: String, color: Int): TextView = TextView(this).apply {
    this.text = text
    setTextColor(color)
    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
    setTypeface(typeface, Typeface.BOLD)
    background = rounded(Theme.current.surfaceAlt, 8)
    setPadding(dp(8), dp(3), dp(8), dp(3))
}
