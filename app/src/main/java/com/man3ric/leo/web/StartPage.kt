package com.man3ric.leo.web

import com.man3ric.leo.core.SiteEntry

/**
 * The built-in start page.
 *
 * A TV browser is usually used for a handful of sites, so the first thing it
 * shows is those sites — as a native-looking, D-pad-navigable grid.
 *
 * It is generated in code and handed to the WebView as a data URL: no file
 * access, no asset loader, no extra dependency, and nothing to download before
 * the first frame appears.
 */
object StartPage {

    /**
     * @param sites the tiles to show
     * @param summary one line about the device, so the user can see that Leo
     *   knows what it is running on (RAM, profile, decoder).
     */
    fun html(sites: List<SiteEntry>, summary: String = ""): String {
        val tiles = sites.joinToString("\n") { site ->
            """
            <a class="tile" href="${escape(site.url)}">
              <span class="name">${escape(site.name)}</span>
              <span class="note">${escape(hostOf(site.url))}</span>
            </a>
            """.trimIndent()
        }

        return """
<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Leo</title>
<style>
  :root { color-scheme: dark; }
  * { box-sizing: border-box; }
  html, body {
    margin: 0; padding: 0; min-height: 100%;
    background: #0A0C10; color: #F3F5F9;
    font-family: sans-serif; -webkit-user-select: none; user-select: none;
  }
  body { padding: 4vh 5vw; }
  header { margin-bottom: 3vh; }
  h1 { margin: 0; font-size: 40px; letter-spacing: 6px; color: #4ADE80; }
  p.sub { margin: 6px 0 0; color: #9AA4B2; font-size: 18px; }
  .grid {
    display: grid; gap: 16px;
    grid-template-columns: repeat(auto-fill, minmax(220px, 1fr));
  }
  .tile {
    display: flex; flex-direction: column; justify-content: center;
    min-height: 104px; padding: 16px 20px;
    background: #151922; color: #F3F5F9; text-decoration: none;
    border: 2px solid #1E2430; border-radius: 12px;
    outline: none;
  }
  .tile .name { font-size: 24px; font-weight: 600; }
  .tile .note { font-size: 15px; color: #9AA4B2; margin-top: 6px; }
  .tile:focus, .tile:focus-visible {
    border-color: #4ADE80; background: #1E2430; outline: none;
  }
  footer {
    margin-top: 3vh;
    color: #9AA4B2; font-size: 15px;
  }
</style>
</head>
<body>
  <header>
    <h1>LEO</h1>
    <p class="sub">Streaming browser</p>
  </header>
  <div class="grid">
$tiles
  </div>
  <footer>$summary</footer>
</body>
</html>
        """.trimIndent()
    }

    private fun escape(value: String): String = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")

    private fun hostOf(url: String): String {
        var rest = url.trim()
        val scheme = rest.indexOf("://")
        if (scheme >= 0) rest = rest.substring(scheme + 3)
        val end = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }
        if (end >= 0) rest = rest.substring(0, end)
        return rest.removePrefix("www.")
    }
}
