package com.man3ric.leo.web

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
data class StartSite(
    val name: String,
    val url: String,
    val note: String = "",
)

object StartPage {

    /** The default set. The real list should come from the owner's watch list. */
    val DEFAULT_SITES: List<StartSite> = listOf(
        StartSite("YouTube", "https://www.youtube.com/tv", "Video"),
        StartSite("Twitch", "https://www.twitch.tv", "Live"),
        StartSite("Pluto TV", "https://pluto.tv", "Free live TV"),
        StartSite("Dailymotion", "https://www.dailymotion.com", "Video"),
        StartSite("Vimeo", "https://vimeo.com", "Video"),
        StartSite("Reddit", "https://www.reddit.com", "Forums"),
        StartSite("Wikipedia", "https://www.wikipedia.org", "Reference"),
        StartSite("Search", "https://duckduckgo.com", "Search the web"),
    )

    /**
     * @param sites the tiles to show
     * @param summary one line about the device, so the user can see that Leo
     *   knows what it is running on (RAM, profile, decoder).
     */
    fun html(sites: List<StartSite> = DEFAULT_SITES, summary: String = ""): String {
        val tiles = sites.joinToString("\n") { site ->
            """
            <a class="tile" href="${site.url}">
              <span class="name">${site.name}</span>
              <span class="note">${site.note}</span>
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
    margin: 0; padding: 0; height: 100%;
    background: #0A0C10; color: #F3F5F9;
    font-family: sans-serif; -webkit-user-select: none; user-select: none;
    overflow: hidden;
  }
  body { padding: 4vh 5vw; }
  header { margin-bottom: 4vh; }
  h1 { margin: 0; font-size: 42px; letter-spacing: 6px; color: #4ADE80; }
  p.sub { margin: 6px 0 0; color: #9AA4B2; font-size: 18px; }
  .grid {
    display: grid; gap: 18px;
    grid-template-columns: repeat(auto-fill, minmax(230px, 1fr));
  }
  .tile {
    display: flex; flex-direction: column; justify-content: center;
    min-height: 108px; padding: 18px 22px;
    background: #151922; color: #F3F5F9; text-decoration: none;
    border: 2px solid #1E2430; border-radius: 12px;
    outline: none;
  }
  .tile .name { font-size: 26px; font-weight: 600; }
  .tile .note { font-size: 16px; color: #9AA4B2; margin-top: 6px; }
  .tile:focus, .tile:focus-visible {
    border-color: #4ADE80; background: #1E2430; outline: none;
  }
  footer {
    position: fixed; left: 5vw; right: 5vw; bottom: 3vh;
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
}
