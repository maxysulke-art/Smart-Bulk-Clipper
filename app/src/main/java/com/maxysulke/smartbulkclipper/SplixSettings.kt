package com.maxysulke.smartbulkclipper

import android.content.Context

enum class ExportMode(val label: String) {
    INDIVIDUAL("Individual Videos to Gallery"),
    ZIP("ZIP Archive");

    companion object {
        fun fromWire(value: String?): ExportMode =
            entries.firstOrNull { it.name == value } ?: INDIVIDUAL
    }
}

data class SplixSettings(
    val exportMode: ExportMode = ExportMode.INDIVIDUAL,
    val deleteOriginalAfterExport: Boolean = false,
    val keepScreenAwake: Boolean = true,
    val aspectRatio: AspectRatio = AspectRatio.ORIGINAL,
    val preRollSeconds: Int = 0,
    val postRollSeconds: Int = 0
)

object SplixSettingsStore {
    private const val PREFS = "splix_preferences"

    fun read(context: Context): SplixSettings {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return SplixSettings(
            exportMode = ExportMode.fromWire(prefs.getString("export_mode", ExportMode.INDIVIDUAL.name)),
            deleteOriginalAfterExport = prefs.getBoolean("delete_original", false),
            keepScreenAwake = prefs.getBoolean("keep_screen_awake", true),
            aspectRatio = AspectRatio.fromWire(prefs.getString("aspect_ratio", AspectRatio.ORIGINAL.name)),
            preRollSeconds = prefs.getInt("pre_roll", 0).coerceIn(0, 2),
            postRollSeconds = prefs.getInt("post_roll", 0).coerceIn(0, 2)
        )
    }

    fun write(context: Context, settings: SplixSettings) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("export_mode", settings.exportMode.name)
            .putBoolean("delete_original", settings.deleteOriginalAfterExport)
            .putBoolean("keep_screen_awake", settings.keepScreenAwake)
            .putString("aspect_ratio", settings.aspectRatio.name)
            .putInt("pre_roll", settings.preRollSeconds.coerceIn(0, 2))
            .putInt("post_roll", settings.postRollSeconds.coerceIn(0, 2))
            .apply()
    }
}
