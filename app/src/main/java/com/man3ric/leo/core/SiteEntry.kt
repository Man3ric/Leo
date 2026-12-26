package com.man3ric.leo.core

/**
 * A site on the start page.
 *
 * The list is the user's, not ours: it starts with a sensible default and can
 * be edited on the TV itself, so nobody has to wait for a new build to add
 * the sites they actually watch.
 */
data class SiteEntry(
    val name: String,
    val url: String,
)
