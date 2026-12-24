package io.github.bl3xand.apkcloner.settings

import androidx.annotation.StyleRes
import androidx.appcompat.app.AppCompatDelegate
import io.github.bl3xand.apkcloner.R

/**
 * Whether the app is shown light or dark. [SYSTEM] is what the app always did: the DayNight
 * theme follows the system. The choice is stored in [AppSettings] and handed to AppCompat in
 * App.onCreate, before any screen is built, and again from the settings when it changes.
 */
enum class ThemeMode(val nightMode: Int) {
    SYSTEM(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM),
    LIGHT(AppCompatDelegate.MODE_NIGHT_NO),
    DARK(AppCompatDelegate.MODE_NIGHT_YES),
}

/**
 * The accent colour of the app: the primary, secondary and tertiary families of the Material
 * colour scheme. [DEFAULT] applies nothing, so the dynamic colours of the base theme (the
 * wallpaper palette on Android 12 and newer) show through as before. Any other choice is a
 * theme overlay (res/values/themes_accent.xml, dark tones in values-night) that MainActivity
 * applies over the base theme before its content is built; sheets and dialogs wrap the
 * activity, so they take the same colours. [swatch] is the colour of the picker's circle,
 * a mid tone of the palette; 0 for [DEFAULT], whose circle is drawn as a colour wheel.
 */
enum class AccentColor(@StyleRes val overlayRes: Int, val swatch: Int) {
    DEFAULT(0, 0),
    TEAL(R.style.ThemeOverlay_ApkCloner_Accent_Teal, 0xFF0F867A.toInt()),
    ORANGE(R.style.ThemeOverlay_ApkCloner_Accent_Orange, 0xFFC5550A.toInt()),
    BLUE(R.style.ThemeOverlay_ApkCloner_Accent_Blue, 0xFF1976E0.toInt()),
    PURPLE(R.style.ThemeOverlay_ApkCloner_Accent_Purple, 0xFF9B55D7.toInt()),
    PINK(R.style.ThemeOverlay_ApkCloner_Accent_Pink, 0xFFE02670.toInt()),
    GREEN(R.style.ThemeOverlay_ApkCloner_Accent_Green, 0xFF248935.toInt()),
}
