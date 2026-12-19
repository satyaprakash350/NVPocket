package io.sp.nvpocket.settings

import android.os.Bundle
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.appcompat.app.AppCompatActivity
import io.sp.nvpocket.Earcons
import io.sp.nvpocket.R
import io.sp.nvpocket.SoundPrefs

/**
 * Navigation sounds: one switch, and a plain explanation of what the tones mean.
 *
 * The tones are the port's own, generated for it, and the volume follows the speech volume, so
 * this screen holds one control and no numbers. It is reachable from Preferences and from the
 * Speech panel, because a user who turns the sounds off will look in either place.
 */
class NavigationSoundsActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = getString(R.string.sounds_title)

        val pad = SettingsControls.dp(this, 16)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }

        column.addView(SettingsControls.paragraph(this, getString(R.string.sounds_explanation)))
        column.addView(
            SettingsControls.switchRow(
                this,
                getString(R.string.sounds_enabled),
                SoundPrefs.enabled(this),
            ) { on ->
                SoundPrefs.setEnabled(this, on)
                // One tone as confirmation, so the switch is audible as well as visible.
                if (on) Earcons.play(R.raw.earcon_button)
            },
        )
        column.addView(SettingsControls.paragraph(this, getString(R.string.sounds_volume_note)))

        setContentView(ScrollView(this).apply { addView(column) })
    }
}
