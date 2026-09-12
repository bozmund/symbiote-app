package hr.bozmund.symbiote

import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** A network failure in plain words; any other error keeps its own message. */
internal fun friendlyError(e: Throwable, host: String = "github.com"): String = when (e) {
    is UnknownHostException -> "The phone can't reach $host (no internet or DNS). If Tailscale is on, check its DNS settings."
    is SocketTimeoutException -> "$host took too long to answer. Check the phone's connection."
    is ConnectException -> "Couldn't connect to $host. Check the phone's connection."
    is SSLException -> "The secure connection to $host failed (${e.message ?: "TLS error"})."
    else -> e.message ?: "Unknown error."
}
