package com.gallerysync.app.player

import android.net.Uri

/**
 * Validates that media URIs supplied for in-app video playback are either local content/file
 * URIs (MediaStore content:// or local filesystem file:// URIs) or in-app streaming URIs (gallerysync-stream://).
 *
 * Remote URLs (http/https), raw Telegram file IDs, empty URIs, and other unsupported schemes
 * are strictly rejected.
 */
object LocalMediaUriValidator {

    const val SCHEME_CONTENT = "content"
    const val SCHEME_FILE = "file"
    const val SCHEME_STREAM = "gallerysync-stream"

    /**
     * Returns true if [uri] is a valid local media URI (scheme is "content" or "file").
     */
    fun isLocalMediaUri(uri: Uri?): Boolean {
        if (uri == null) return false
        val uriString = uri.toString().trim()
        if (uriString.isEmpty()) return false

        val scheme = uri.scheme?.lowercase()?.trim() ?: return false
        if (scheme != SCHEME_CONTENT && scheme != SCHEME_FILE) return false

        // Ensure scheme-specific part or path is non-empty
        val ssp = uri.schemeSpecificPart?.trim()
        val path = uri.path?.trim()
        return !ssp.isNullOrEmpty() || !path.isNullOrEmpty()
    }

    /**
     * Returns true if [uriString] can be parsed into a valid local media URI.
     */
    fun isLocalMediaUri(uriString: String): Boolean {
        val trimmed = uriString.trim()
        if (trimmed.isEmpty()) return false
        return try {
            isLocalMediaUri(Uri.parse(trimmed))
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Returns true if [uri] is a valid in-app streaming URI (scheme is "gallerysync-stream").
     */
    fun isStreamingMediaUri(uri: Uri?): Boolean {
        if (uri == null) return false
        val uriString = uri.toString().trim()
        if (uriString.isEmpty()) return false

        val scheme = uri.scheme?.lowercase()?.trim() ?: return false
        if (scheme != SCHEME_STREAM) return false

        val ssp = uri.schemeSpecificPart?.trim()
        val path = uri.path?.trim()
        return !ssp.isNullOrEmpty() || !path.isNullOrEmpty()
    }

    /**
     * Returns true if [uriString] can be parsed into a valid in-app streaming URI.
     */
    fun isStreamingMediaUri(uriString: String): Boolean {
        val trimmed = uriString.trim()
        if (trimmed.isEmpty()) return false
        return try {
            isStreamingMediaUri(Uri.parse(trimmed))
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Returns true if [uri] is valid for playback in GallerySync (local media or streaming).
     */
    fun isPlaybackUri(uri: Uri?): Boolean {
        return isLocalMediaUri(uri) || isStreamingMediaUri(uri)
    }

    /**
     * Returns true if [uriString] is valid for playback in GallerySync (local media or streaming).
     */
    fun isPlaybackUri(uriString: String): Boolean {
        return isLocalMediaUri(uriString) || isStreamingMediaUri(uriString)
    }

    /**
     * Validates that [uri] is a local media URI, returning [uri] on success
     * or throwing [IllegalArgumentException] if invalid.
     */
    fun requireLocalMediaUri(uri: Uri): Uri {
        require(isLocalMediaUri(uri)) {
            "Invalid or non-local media URI '$uri'. GallerySync video playback requires local content:// or file:// URIs."
        }
        return uri
    }

    /**
     * Validates that [uri] is a valid playback URI (local media or gallerysync-stream),
     * returning [uri] on success or throwing [IllegalArgumentException] if invalid.
     */
    fun requirePlaybackUri(uri: Uri): Uri {
        require(isPlaybackUri(uri)) {
            "Invalid media URI '$uri'. GallerySync video playback requires local content:// or file:// URIs, or gallerysync-stream:// URIs."
        }
        return uri
    }
}

