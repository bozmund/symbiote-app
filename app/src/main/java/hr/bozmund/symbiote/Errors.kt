package hr.bozmund.symbiote

import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** A network failure in plain words; any other error keeps its own message. */
internal fun friendlyError(e: Throwable, host: String = "github.com"): String = when (e) {
    is UnknownHostException -> "The phone can't reach $host (no internet or DNS). If the VPN is on, check its DNS settings."
    is SocketTimeoutException -> "$host took too long to answer. Check the phone's connection."
    is ConnectException -> "Couldn't connect to $host. Check the phone's connection."
    is SSLException -> "The secure connection to $host failed (${e.message ?: "TLS error"})."
    else -> e.message ?: "Unknown error."
}

/** Why the chat link to the Pi bridge could not open, in plain words. */
internal fun connectFailure(e: Throwable, httpCode: Int?, base: String): String = when (httpCode) {
    401, 403 -> "mony refused the token. Pair the phone again (Settings, Pair phone by QR)."
    404 -> "$base is not the Pi bridge (no chat there). Check the URL in Settings."
    null -> when (e) {
        is UnknownHostException -> "Can't find ${hostOf(base)}. Is the VPN (Pangolin) connected?"
        is SocketTimeoutException, is ConnectException -> "Can't reach mony at $base. Is the VPN (Pangolin) connected?"
        else -> friendlyError(e, hostOf(base))
    }
    else -> "mony answered HTTP $httpCode at $base."
}

private fun hostOf(base: String): String =
    base.substringAfter("://").substringBefore('/').substringBefore(':').ifBlank { base }
