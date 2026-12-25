package com.via.himalaya.util

/**
 * A short code for why a trek download failed, for the `reason` of the
 * download_failed event; the exact text goes in `error` beside it.
 *
 * Read from the message the download path builds (TrekRepositoryImpl and
 * TrekDownloadService), so the order matters: the network and storage causes
 * are checked before the step that hit them.
 */
fun downloadFailureReason(message: String?): String {
    val m = message.orEmpty().lowercase()
    return when {
        m.isBlank() -> "unknown"
        "unable to resolve host" in m || "no address associated" in m ||
            "failed to connect" in m || "network is unreachable" in m ||
            "connection reset" in m || "software caused connection abort" in m ||
            // iOS (NSURLErrorDomain): -1009 offline, -1003 host not found,
            // -1004 cannot connect, -1005 connection lost.
            "appears to be offline" in m || "code=-1009" in m ||
            "hostname could not be found" in m || "could not connect to the server" in m ||
            "network connection was lost" in m -> "no_network"
        "timeout" in m || "timed out" in m -> "timeout"
        "diskfull" in m || "no space" in m -> "disk_full"
        "offline map style" in m -> "map_style"
        "map tiles" in m -> "map_tiles"
        "routes" in m -> "routes"
        "trek details" in m -> "server"
        else -> "unknown"
    }
}

/**
 * What to show the user for an error [message] from a network call: a plain
 * line for no connection or a timeout instead of the raw exception text
 * ("Unable to resolve host ..."); otherwise [fallback], or the message itself.
 */
fun userErrorMessage(message: String?, fallback: String? = null): String =
    when (downloadFailureReason(message)) {
        "no_network" -> "No internet connection. Connect and try again."
        "timeout" -> "The connection is too slow. Please try again."
        else -> fallback ?: message ?: "Something went wrong. Please try again."
    }
