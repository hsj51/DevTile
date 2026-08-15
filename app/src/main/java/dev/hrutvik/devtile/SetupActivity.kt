package dev.hrutvik.devtile

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

/**
 * How to grant WRITE_SECURE_SETTINGS.
 *
 * Reached from the main screen only while the permission is missing, since once
 * it's granted there is nothing here worth reading. The commands are selectable
 * and copyable because the alternative is retyping a 70-character package name.
 */
class SetupActivity : AppCompatActivity() {

    private lateinit var statusText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(Space.EDGE), dp(Space.GAP), dp(Space.EDGE), dp(Space.SECTION * 2))
        }

        content.addView(backButton { finish() })

        content.addView(brandHeader("Granting the permission"))

        statusText = TextView(this).apply { textSize = 15f }
        content.addView(statusText, rowParams(topMargin = dp(Space.GAP)))

        content.addView(
            body(
                "DevTile writes developer flags and the device proxy, which live " +
                    "behind WRITE_SECURE_SETTINGS. That's a signature|privileged " +
                    "permission, so no app can ask you for it — it has to come from " +
                    "a shell. It survives reboots and app restarts, but not an " +
                    "uninstall."
            ),
            rowParams(topMargin = dp(Space.PANEL))
        )

        val grant = SecureSettings.grantCommand(packageName)
        content.addView(eyebrow("From a computer"), rowParams(topMargin = dp(Space.SECTION)))
        content.addView(commandBlock(grant), rowParams(topMargin = dp(Space.TIGHT)))
        content.addView(copyButton("Copy command", grant), rowParams(topMargin = dp(Space.TIGHT)))

        val root = "su -c \"pm grant $packageName " +
            "android.permission.WRITE_SECURE_SETTINGS\""
        content.addView(eyebrow("Rooted, no cable"), rowParams(topMargin = dp(Space.SECTION)))
        content.addView(commandBlock(root), rowParams(topMargin = dp(Space.TIGHT)))
        content.addView(copyButton("Copy root command", root), rowParams(topMargin = dp(Space.TIGHT)))

        val verify = "adb shell dumpsys package $packageName | grep WRITE_SECURE_SETTINGS"
        content.addView(eyebrow("Check it worked"), rowParams(topMargin = dp(Space.SECTION)))
        content.addView(commandBlock(verify), rowParams(topMargin = dp(Space.TIGHT)))

        content.addView(
            body("Come back here after running it — the status above updates itself.")
                .apply { textSize = 13f },
            rowParams(topMargin = dp(Space.PANEL))
        )

        val scroll = ScrollView(this).apply {
            addView(
                content,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        // State uses the state scale, never the brand accent: green means live,
        // amber means this needs you.
        val granted = SecureSettings.canWrite(this)
        statusText.text = if (granted) "Granted — you're all set" else "Not granted yet"
        statusText.setTextColor(if (granted) live() else attention())
    }

    /** The command itself, in the app's value voice: monospace, selectable. */
    private fun commandBlock(command: String) = TextView(this).apply {
        text = command
        textSize = 13f
        typeface = Typeface.MONOSPACE
        setTextIsSelectable(true)
        setTextColor(textColor())
        background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            setColor(panel())
            setStroke(dp(Space.HAIR), edge())
        }
        setPadding(dp(Space.PANEL), dp(Space.ROW), dp(Space.PANEL), dp(Space.ROW))
        setLineSpacing(dp(3).toFloat(), 1f)
    }

    private fun copyButton(label: String, command: String) = ghostButton(label, accent()) {
        getSystemService(ClipboardManager::class.java)
            ?.setPrimaryClip(ClipData.newPlainText("DevTile", command))
        // Android 13+ shows its own copy confirmation, so don't double up.
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) {
            Toast.makeText(this@SetupActivity, "Copied", Toast.LENGTH_SHORT).show()
        }
    }
}
