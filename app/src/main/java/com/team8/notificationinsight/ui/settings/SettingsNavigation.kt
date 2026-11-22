package com.team8.notificationinsight.ui.settings

/** null reveals the saved tab beneath settings; child pages never recreate that tab. */
internal fun settingsParent(page: String?, collectionFromSettings: Boolean): String? = when (page) {
    null, "menu" -> null
    "collection" -> if (collectionFromSettings) "menu" else null
    else -> "menu"
}
