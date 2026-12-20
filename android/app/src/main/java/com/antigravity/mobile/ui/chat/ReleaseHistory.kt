package com.antigravity.mobile.ui.chat

import android.content.Context
import com.antigravity.mobile.BuildConfig
import com.antigravity.mobile.uiText

internal fun recordInstalledVersion(context: Context) {
    val store = context.getSharedPreferences("installed_versions",Context.MODE_PRIVATE)
    val key = BuildConfig.VERSION_CODE.toString()
    if (store.getString(key,null) != BuildConfig.VERSION_NAME)
        store.edit().putString(key, BuildConfig.VERSION_NAME).apply()
}

internal fun installedVersions(context: Context) =
    context.getSharedPreferences("installed_versions",Context.MODE_PRIVATE).all.mapNotNull { (key,value) ->
        key.toIntOrNull()?.let { it to value.toString() }
    }.toMap()

internal fun releaseHeadings(name: String, code: Int, installed: Map<Int,String>): List<String> = buildList {
    val versions = installed + (46 to "6.7.1") + (code to name)
    for ((number,version) in versions.toSortedMap(reverseOrder())) {
        if (number <= 45 || number > code) continue
        add("### v$version ($number)")
        if (number == 47) {
            add("- " + uiText("Antigravity CLI artık Codex, Claude ve OpenCode gibi resmî kaynaktan SHA-512 doğrulamasıyla sonradan kurulup güncellenebilir."))
            add("- " + uiText("Ortak Ekip ajanları için canlı device-ctl/browser-ctl desteği ve OpenCode için birleşik model/efor seçicisi eklendi."))
        }
        if (number == 46) {
            add("- " + uiText("OpenCode ile tekli sohbet, ekip görevleri ve model seçimi aynı ekranda."))
            add("- " + uiText("Ekip görevi durursa yeni mesaj gönderebilir veya eksik adımları yeniden deneyebilirsiniz."))
        }
        add("")
    }
}
