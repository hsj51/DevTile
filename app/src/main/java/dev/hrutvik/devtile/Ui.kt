package dev.hrutvik.devtile

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.core.widget.ImageViewCompat

/**
 * The visual system, in one place.
 *
 * DevTile exists because Android won't tell you the true state of these
 * switches, and the whole app is built on verifying rather than assuming. The
 * design follows from that: it reads as an instrument panel.
 *
 *  - Labels are proportional; **every value is monospace**, because every value
 *    on these screens came out of `adb` — addresses, ports, settings keys.
 *  - Structure is condensed, tracked, upper case. Content never is.
 *  - Brand and state are separate colour scales, so an accent-coloured control
 *    can never be misread as "this is on".
 *
 * Colours come from resources so `values-night` supplies the pure-black variant
 * without a single branch in code.
 */

// -- tokens -------------------------------------------------------------------

fun Context.ink() = ContextCompat.getColor(this, R.color.ink)
fun Context.panel() = ContextCompat.getColor(this, R.color.panel)
fun Context.edge() = ContextCompat.getColor(this, R.color.edge)
fun Context.textColor() = ContextCompat.getColor(this, R.color.text)
fun Context.textDim() = ContextCompat.getColor(this, R.color.text_dim)
fun Context.live() = ContextCompat.getColor(this, R.color.live)
fun Context.attention() = ContextCompat.getColor(this, R.color.attention)
fun Context.danger() = ContextCompat.getColor(this, R.color.danger)
fun Context.accent() = ContextCompat.getColor(this, R.color.accent)
fun Context.accentWash() = ContextCompat.getColor(this, R.color.accent_wash)

fun Context.dp(value: Int) = (value * resources.displayMetrics.density).toInt()

/** Spacing rhythm. Everything is one of these; nothing is a stray number. */
object Space {
    const val HAIR = 1
    const val TIGHT = 6
    const val ROW = 12
    const val PANEL = 16
    const val GAP = 20
    const val SECTION = 28
    const val EDGE = 20
}

private val CONDENSED: Typeface = Typeface.create("sans-serif-condensed", Typeface.NORMAL)
private val CONDENSED_BOLD: Typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
private val MEDIUM: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

fun rowParams(topMargin: Int = 0) = LinearLayout.LayoutParams(
    LinearLayout.LayoutParams.MATCH_PARENT,
    LinearLayout.LayoutParams.WRAP_CONTENT
).apply { this.topMargin = topMargin }

// -- type roles ---------------------------------------------------------------

/** Row titles and anything the eye lands on first. */
fun Context.title(text: String) = TextView(this).apply {
    this.text = text
    textSize = 17f
    typeface = MEDIUM
    setTextColor(textColor())
}

/** Explanatory prose. Never carries data. */
fun Context.body(text: String) = TextView(this).apply {
    this.text = text
    textSize = 14f
    setTextColor(textDim())
    setLineSpacing(dp(3).toFloat(), 1f)
}

/**
 * Anything that came from the system: addresses, ports, settings keys, adb
 * commands. Monospace is the rule that makes the app feel measured rather than
 * decorated.
 */
fun Context.value(text: String, color: Int = textColor()) = TextView(this).apply {
    this.text = text
    textSize = 13f
    typeface = Typeface.MONOSPACE
    setTextColor(color)
}

/** Structural label. Condensed, tracked, upper case — only ever used for structure. */
fun Context.eyebrowLabel(text: String) = TextView(this).apply {
    this.text = text.uppercase()
    textSize = 11f
    typeface = CONDENSED_BOLD
    letterSpacing = 0.18f
    setTextColor(textDim())
}

// -- structure ----------------------------------------------------------------

/**
 * A section heading with an optional live readout on the right.
 *
 * The readout is the point: the eyebrow reports something true about the panel
 * below it (how many switches are on, how many networks are saved) rather than
 * just naming it.
 */
fun Context.eyebrow(label: String, readout: String? = null): LinearLayout {
    val row = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(4), 0, dp(4), dp(Space.TIGHT))
    }
    row.addView(
        eyebrowLabel(label),
        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    )
    if (readout != null) {
        row.addView(value(readout, textDim()).apply { textSize = 12f })
    }
    return row
}

/** Rounded surface that groups related rows. */
fun Context.panelBox(): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    background = GradientDrawable().apply {
        cornerRadius = dp(18).toFloat()
        setColor(panel())
        setStroke(dp(Space.HAIR), edge())
    }
    setPadding(dp(Space.PANEL), dp(Space.TIGHT), dp(Space.PANEL), dp(Space.TIGHT))
}

/** Hairline between rows inside a panel. */
fun Context.rowDivider() = View(this).apply {
    setBackgroundColor(edge())
    layoutParams = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, dp(Space.HAIR)
    )
}

/** Small filled dot used where there is no switch to carry the state. */
fun Context.statusDot(color: Int) = View(this).apply {
    background = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
    }
    layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply {
        marginEnd = dp(Space.TIGHT + 2)
    }
}

// -- controls -----------------------------------------------------------------

private fun Context.pressable(fill: Int, stroke: Int, radius: Int) = RippleDrawable(
    ColorStateList.valueOf(accentWash()),
    GradientDrawable().apply {
        cornerRadius = dp(radius).toFloat()
        setColor(fill)
        if (stroke != Color.TRANSPARENT) setStroke(dp(Space.HAIR), stroke)
    },
    null
)

/**
 * The one action a screen wants you to take. Sentence case: caps are reserved
 * for structure, so a shouting button would compete with the eyebrows.
 */
fun Context.primaryButton(label: String, onClick: () -> Unit) = Button(this).apply {
    text = label
    isAllCaps = false
    textSize = 15f
    typeface = MEDIUM
    setTextColor(ink())
    background = pressable(accent(), Color.TRANSPARENT, 14)
    stateListAnimator = null
    minHeight = dp(48)
    setPadding(dp(Space.PANEL), 0, dp(Space.PANEL), 0)
    setOnClickListener { onClick() }
}

/** Secondary action: outline only, so it never competes with the primary. */
fun Context.ghostButton(label: String, tint: Int? = null, onClick: () -> Unit) =
    Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 14f
        typeface = MEDIUM
        setTextColor(tint ?: textColor())
        background = pressable(Color.TRANSPARENT, tint ?: edge(), 12)
        stateListAnimator = null
        minHeight = dp(44)
        setPadding(dp(Space.ROW), 0, dp(Space.ROW), 0)
        setOnClickListener { onClick() }
    }

/**
 * Label plus switch, with optional supporting line.
 *
 * Uses the click listener rather than checked-change so callers can set the
 * position programmatically without re-entering the handler.
 */
fun Context.switchRow(
    label: String,
    subtitle: String? = null,
    onFlip: (Boolean) -> Unit
): Pair<LinearLayout, SwitchCompat> {
    val toggle = SwitchCompat(this).apply {
        setOnClickListener { onFlip(isChecked) }
    }
    val column = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(title(label))
        if (subtitle != null) {
            addView(
                body(subtitle).apply { textSize = 13f },
                rowParams(topMargin = dp(2))
            )
        }
    }
    val row = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(56)
        setPadding(0, dp(Space.ROW), 0, dp(Space.ROW))
        addView(column, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        addView(toggle)
    }
    return row to toggle
}

/**
 * Enables or disables a control *and* shows it.
 *
 * The custom backgrounds these controls use don't carry a disabled state the way
 * a stock Button's tint does, so without this a dead button still looks tappable.
 */
fun View.setEnabledVisibly(enabled: Boolean) {
    isEnabled = enabled
    alpha = if (enabled) 1f else 0.38f
}

/**
 * Back affordance for a sub-screen.
 *
 * Sits above the wordmark rather than beside it, so the brand block stays intact
 * and the target keeps a full 44dp without padding the header out of shape.
 */
fun Context.backButton(onClick: () -> Unit) = ImageView(this).apply {
    setImageResource(R.drawable.ic_back)
    ImageViewCompat.setImageTintList(this, ColorStateList.valueOf(textDim()))
    contentDescription = "Back"
    isClickable = true
    isFocusable = true
    background = RippleDrawable(
        ColorStateList.valueOf(accentWash()),
        null,
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.WHITE)
        }
    )
    val pad = dp(10)
    setPadding(pad, pad, pad, pad)
    layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        .apply { marginStart = -dp(10) }
    setOnClickListener { onClick() }
}

// -- identity -----------------------------------------------------------------

/**
 * The wordmark.
 *
 * The `< >` glyph is the app's one piece of state theatre: it sits in the
 * accent normally and turns amber when something needs attention, so the
 * identity itself reports health. Nothing else on screen is allowed to be
 * decorative.
 */
fun Context.brandHeader(tagline: String, attentionState: Boolean = false): LinearLayout {
    val markColor = if (attentionState) attention() else accent()

    val row = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    row.addView(
        ImageView(this).apply {
            setImageResource(R.drawable.ic_dev_options)
            ImageViewCompat.setImageTintList(this, ColorStateList.valueOf(markColor))
        },
        LinearLayout.LayoutParams(dp(26), dp(26))
    )
    row.addView(
        TextView(this).apply {
            text = SpannableStringBuilder("DevTile").apply {
                setSpan(ForegroundColorSpan(textDim()), 3, 7, SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            textSize = 28f
            typeface = CONDENSED_BOLD
            letterSpacing = 0.01f
            setTextColor(textColor())
        },
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginStart = dp(Space.ROW) }
    )

    return LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(row)
        addView(
            TextView(this@brandHeader).apply {
                text = tagline
                textSize = 13f
                typeface = CONDENSED
                letterSpacing = 0.06f
                setTextColor(textDim())
            },
            rowParams(topMargin = dp(2))
        )
    }
}
