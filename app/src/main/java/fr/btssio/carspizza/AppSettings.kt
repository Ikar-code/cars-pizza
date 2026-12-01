package fr.btssio.carspizza

import android.content.Context

/**
 * Réglages vocaux. L'appli est mains libres : il n'y a pas d'écran de réglages. La clé API Gemini
 * vient de `local.properties` (`gemini.apiKey=...`) ou de la variable GEMINI_API_KEY au moment de la
 * compilation, jamais du dépôt. Sans clé, l'appli utilise la reconnaissance vocale d'Android.
 */
class AppSettings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("carspizza_settings", Context.MODE_PRIVATE)

    val geminiApiKey: String
        get() = prefs.getString(KEY_API_KEY, "").orEmpty().ifBlank { BuildConfig.GEMINI_API_KEY }

    val useGemini: Boolean
        get() = prefs.getBoolean(KEY_USE_GEMINI, true)

    private companion object {
        const val KEY_API_KEY = "gemini_api_key"
        const val KEY_USE_GEMINI = "use_gemini"
    }
}
