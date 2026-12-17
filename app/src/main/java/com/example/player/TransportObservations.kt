package com.example.player

/** Last response at this media origin. Neither engine selection nor a cache hit implies a protocol. */
class TransportObservations {
    private var origin: String? = null

    @Volatile var label: String? = null
        private set

    @Synchronized
    fun reset(mediaUrl: String) {
        origin = StreamingNetworkEngine.extractOriginRootUrl(mediaUrl)
        label = null
    }

    @Synchronized
    fun record(url: String, negotiated: String?, client: String) {
        val expected = origin ?: return
        if (expected != StreamingNetworkEngine.extractOriginRootUrl(url)) return
        val protocol = when (val value = negotiated?.lowercase()) {
            "http/1.0" -> "HTTP/1.0"
            "http/1.1" -> "HTTP/1.1"
            "h2", "h2_prior_knowledge", "http/2" -> "HTTP/2"
            else -> if (value == "h3" || value?.startsWith("h3-") == true) "HTTP/3" else null
        }
        label = if (protocol != null) "$protocol ($client)" else client
    }
}
