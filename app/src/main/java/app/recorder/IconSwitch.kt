package app.recorder

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/** Launcher icon variants: one activity-alias per icon color (see the
 *  manifest). Switching enables the chosen alias FIRST and only then disables
 *  the rest, so the launcher never sees zero icons. Unknown or removed values
 *  (e.g. an accent dropped in an update) fall back to red. */
object IconSwitch {
    const val RED = "red"
    const val NAVY = "navy"
    const val BLACK = "black"
    const val WHITE = "white"

    val COMPONENTS: Map<String, String> = mapOf(
        RED to ".icon.AliasRed",
        NAVY to ".icon.AliasNavy",
        BLACK to ".icon.AliasBlack",
        WHITE to ".icon.AliasWhite")

    fun valid(name: String): String = if (COMPONENTS.containsKey(name)) name else RED

    fun apply(ctx: Context, name: String) {
        val pm = ctx.packageManager
        val chosen = COMPONENTS.getValue(valid(name))
        // Alias classes live in the code namespace (app.recorder), NOT in the
        // applicationId (com.temzit.recorder): build the name from a real class.
        val base = MainActivity::class.java.name.substringBeforeLast('.')
        fun component(c: String) = ComponentName(ctx.packageName, base + c)
        // DONT_KILL_APP keeps the app alive; the launcher may need a moment
        // (or a refresh) to show the new icon - the settings row says so.
        try {
            pm.setComponentEnabledSetting(component(chosen),
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP)
            COMPONENTS.forEach { (_, comp) ->
                if (comp != chosen) pm.setComponentEnabledSetting(component(comp),
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP)
            }
        } catch (_: IllegalArgumentException) {
            // Never let a launcher-icon problem take the app down.
        }
    }
}
