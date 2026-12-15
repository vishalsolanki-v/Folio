package com.folio.app.formats.pdf

/** Passwords typed for PDFs, by URI. In memory for this process only, never saved, so one is asked for once. */
object PdfPasswords {
    private val typed = java.util.concurrent.ConcurrentHashMap<String, String>()

    operator fun get(uri: String): String? = typed[uri]
    operator fun set(uri: String, password: String) { typed[uri] = password }
    fun forget(uri: String) { typed.remove(uri) }
}
