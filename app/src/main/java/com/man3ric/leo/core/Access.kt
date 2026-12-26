package com.man3ric.leo.core

import android.app.Activity

/**
 * How a screen reaches Leo's shared state.
 *
 * Deliberately *not* routed through the Application object. Preferences live
 * in SharedPreferences, which the framework caches per file, so there is no
 * reason for a screen to depend on the Application being our own subclass —
 * and a screen that does is a screen that can crash on a device where the
 * manifest is not what we think it is.
 */

/** Leo's preferences. Safe on any screen, in any process. */
fun Activity.leoPrefs(): PrefStore = PrefStore(this)

/** Leo's application, when this process really has one. */
fun Activity.leoApplication(): LeoApplication? = application as? LeoApplication
