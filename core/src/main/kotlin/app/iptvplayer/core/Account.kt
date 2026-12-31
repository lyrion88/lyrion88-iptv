package app.iptvplayer.core

/** [serverUrl] ist normalisiert: Schema, Host und Port, ohne Schraegstrich am Ende. */
data class Account(val serverUrl: String, val username: String, val password: String) {
    // Zugangsdaten duerfen nie in Protokollen landen.
    override fun toString() = "Account(***)"
}

data class AccountInfo(
    val active: Boolean,
    val expiresAtMs: Long?,
    /** null, wenn der Anbieter nichts Brauchbares nennt. */
    val maxConnections: Int?,
    /** Zum Beispiel "ts" und "m3u8". */
    val outputFormats: List<String>,
)

/** Fehler, die die Oberflaeche unterscheiden kann. Meldungen enthalten keine Adressen oder Zugangsdaten. */
sealed class ProviderException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class WrongCredentials : ProviderException("Anmeldung abgelehnt")
    class AccountInactive : ProviderException("Zugang abgelaufen oder gesperrt")
    class Unreachable(cause: Throwable? = null) : ProviderException("Server nicht erreichbar", cause)
    class InvalidResponse(cause: Throwable? = null) : ProviderException("Unerwartete Antwort des Servers", cause)
}
