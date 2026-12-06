package com.cardlab.android

import java.net.URI

/** Ordered, bounded input; duplicates deliberately remain distinct occurrences. */
internal fun parseProbeBatch(input: String): List<String>? {
    if (input.length > 21_000) return null
    val urls = input.lineSequence().map(String::trim).filter(String::isNotBlank).toList()
    if (urls.size !in 1..10) return null
    return urls.map { value ->
        if (value.length > 2048) return null
        val uri = runCatching { URI(value) }.getOrNull() ?: return null
        if (uri.scheme != "https" || uri.host.isNullOrBlank() ||
            uri.userInfo != null || uri.fragment != null) return null
        uri.toASCIIString()
    }
}
