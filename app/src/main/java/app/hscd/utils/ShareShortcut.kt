package app.hscd.utils

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import app.hscd.MainActivity
import app.hscd.R

/** Lets Android offer HSCD in the top row of the share sheet, for any kind of content. */
object ShareShortcut {
    private const val ID = "honor"
    private const val CATEGORY = "app.hscd.category.SEND"

    fun publish(context: Context) {
        try {
            ShortcutManagerCompat.pushDynamicShortcut(
                context,
                ShortcutInfoCompat.Builder(context, ID)
                    .setShortLabel(context.getString(R.string.shortcut_short))
                    .setLongLabel(context.getString(R.string.shortcut_long))
                    .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
                    .setIntent(Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW))
                    .setCategories(setOf(CATEGORY))
                    .setLongLived(true)
                    .build()
            )
        } catch (e: RuntimeException) {
            Diag.log("could not add share shortcut", e)
        }
    }
}
