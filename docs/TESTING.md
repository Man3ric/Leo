# Installing and testing Leo on your TV

No command line, no `adb`, no scripts. You need: the APK file, the TV's remote,
and your phone (to download the file and, optionally, to photograph the screen).

---

## 1. Get the APK

**On your phone** — open this link and download the file:

> **https://github.com/Man3ric/Leo/releases/tag/dev-latest**

Tap **leo-dev.apk** (about 3 MB). The page also has a `leo-dev.apk.sha256`
checksum, for the curious.

The build is signed with Leo's preview key, so it installs normally and updates in
place over later preview builds.

### Getting the file onto the TV

Pick whichever is easiest for you:

| Method | How |
|---|---|
| **The TV's own browser** | Open the releases link *in the TV's browser*, download `leo-dev.apk`, then open it from the TV's **Downloads** app |
| **A file manager on the TV** | Copy the APK onto a USB stick or SD card, plug it into the TV, open it with the TV's file manager |
| **Wi-Fi transfer** | Any app that sends files over your local network (LocalSend, Snapdrop, KDE Connect, a shared cloud drive) — send the APK to the TV, then open it from the TV's file manager or Downloads app |
| **The TV's file manager opening a URL** | If the TV has a file manager that can "download from URL", point it at the direct link: <https://github.com/Man3ric/Leo/releases/download/dev-latest/leo-dev.apk> |

### Allow the install

Android blocks APKs from unknown sources by default. The TV will offer to turn the
permission on the first time ("Settings → Security → Install unknown apps" for the
app you are installing from). Allow it, then install.

If the TV has no file manager at all, open the APK from the **Downloads** app
(Settings → Apps → see system apps → Downloads), or install a file manager first.

---

## 2. Two-minute test

Turn the TV on. Leo should appear in the **app row** on the home screen (and, if your
TV shows a full app list, under "Apps" / "Leo").

Press **OK** on Leo. You get a home screen with one big tile and six buttons:

| Button | What to check |
|---|---|
| **Cinejoy** | The big tile at the top. Press **OK** and it should open Cinejoy. This is the site's default homepage, so it is also what **Browse** opens. |
| **Browse** | Opens the browser straight on Cinejoy. |
| **My sites** | The tiles on the start page. **Add** your own sites here (name + address) and **Remove** the ones you do not want. Cinejoy is marked **Pinned**: it stays at the top and cannot be removed. |
| **History** | Pages you have visited. Select one to reopen it. |
| **Bookmarks** | Pages you saved. Save one from the browser with the **Save** button, then find it here. |
| **Settings** | Choose a performance profile, toggle ad blocking, pick the **site layout** (TV/mobile or Desktop), and turn **safety checks** off. |
| **Diagnostics** | Prints what Leo found out about the TV. **Photograph this screen** — that is the most valuable thing you can send me. |

Every one of those buttons must open a screen. If any of them closes the app
or flashes and returns to the TV home screen, that is a crash — jump to
[section 5](#5-if-something-goes-wrong-on-the-tv), which now has a way to show me
exactly what went wrong.

While you are in the browser there are two bars:

- The top bar has **Back**, **Forward**, **Reload**, a URL field and **Go**.
- The second bar has **Home** (the default homepage), **Sites** (all your tiles
  as a grid), **Menu** (back to the home screen), **Save** (saves the page you
  are on — it then reads **Saved**), **Bookmarks** and **Downloads**.

To type a URL, press **OK** on the URL field and use the TV's own keyboard.
**Pressing ENTER on the keyboard should load the page** — if it does nothing,
that is a bug and I want to know.

Press **BACK** to go back a page.

### If Cinejoy is still a blank page

Work down this list, in order:

0. **Update the TV's browser engine.** The TV that reported back runs
   WebView **83** — from 2020. Modern sites (Cinejoy is built with Svelte,
   which asks for Chrome 96 or newer) call JavaScript features that engine
   does not have, so the page dies on load and shows nothing. Leo now
   supplies the most common missing pieces itself, but it cannot supply
   everything. On the TV, open the **Play Store** and update
   **Android System WebView** (and **Chrome**, if it is installed), then
   force-stop Leo (Settings → Apps → Leo → Force stop) and open it again.
   No Play Store on the TV? Then the engine can only be updated by the TV
   manufacturer — tell me, because that changes what Leo has to work
   around.
1. **Menu → Settings → Safety checks → off**, then open Cinejoy again.
   Google sometimes flags a whole streaming domain, and when it does Leo
   shows the warning page instead of the site. It looks like a broken
   browser, so this is worth trying.
2. **Menu → Settings → Site layout → Desktop**, then open Cinejoy again.
   Some services only ship a desktop player.
3. Open **Diagnostics** and photograph the top of the screen. The reason a
   page failed is printed at the top under "Last failure" — since this
   build it includes the actual JavaScript error the page died with (for
   example "replaceAll is not a function"), an HTTP refusal from the site,
   and renderer crashes. That line is exactly what I need.

### Using Leo with the remote

Leo boots **full-screen with no toolbar**, straight on Cinejoy. The app's
menu (sites, settings, history, bookmarks) is behind the toolbar's
**Menu** button — there is no menu screen in the way any more.

- **MENU button** on the remote (INFO works too) floats the toolbar over
  the page. Press MENU again — or simply stop pressing buttons for a few
  seconds — and it tucks itself away. A hint at the bottom of the screen
  reminds you for the first few seconds.
- **D-pad** moves through the page itself: posters, links and buttons get
  a green outline, including sideways-scrolling rows — the outline pulls
  the row along as you step through it. **OK** opens the highlighted item.
  No mouse cursor needed. Pressing an arrow at the edge of what's
  focusable scrolls the page or row instead.
- **Settings scrolls.** **Menu → Settings**: keep pressing DOWN and the
  list follows the highlight all the way to the last toggle; UP scrolls
  back. Nothing is off-screen any more, and the **Close** button is pinned
  at the bottom so it is always within reach.
- **Site-player controls stay while you use them.** If a film ends up in
  the site's own player instead of Leo's, every D-pad press also pretends
  to move a mouse. Walk slowly to the servers icon — the controls should
  stay visible instead of fading mid-choice.
- **BACK** goes back a page. With the toolbar showing, BACK tucks it away
  first; at the very start of the history it brings the toolbar up, and
  once more leaves Leo. Inside the Leo player or a page's fullscreen
  video, BACK (or MENU) simply leaves fullscreen — you can never be
  trapped in a player again.
- To type an address: **MENU** → **OK** on the URL field → type → **ENTER**.
  Afterwards the keyboard closes and the D-pad belongs to the page again.

Two settings exist for awkward sites (**Menu → Settings**):

- **Remote navigation (D-pad): off** — for the rare player that grabs the
  arrow keys for itself. Arrows then scroll the page the plain WebView way.
- **Leo player for streams: on** (the default) — when a film starts
  playing in the page, Leo hands it to its own fullscreen player: any
  D-pad press shows the controls (seek, volume, time — hold LEFT/RIGHT to seek faster and faster), they tuck away
  after a few seconds, and BACK returns to the page. No hunting for the
  site's fullscreen button. Turn it off to stay in the site's player.
  If a stream refuses to play, the Leo player says so on screen instead
  of showing a black picture. If Leo is handed a stream with no sound
  track — or the stream errors — it now hands you straight back to the
  site's player and won't grab that film again, so there's no tug-of-war
  between the two players.
- **Leo player: retry** (in the toolbar, MENU) — if a film fell back to the site's
  player, this forgets the failure: the next time anything plays, Leo's player takes
  over again. No app restart needed.
- **Skip server** (in the toolbar, MENU) — if a server's streams keep glitching
  (Cinejoy's **Light** is the known one), press this while the film is on that
  server: Leo blocks its stream host, so when you play the film again the site
  moves to its next server (**Nebula**, **Solara**…). Settings → **Skipped servers**
  shows how many are blocked; select it to allow them all again.
- **Remote drag for lists: off** (Settings) — sites like Cinejoy ask you to drag
  server rows into your preferred order, which a remote cannot do. Turn this on
  (then reload the page): focus a row, press **OK** to pick it up, **▲ ▼** to move
  it one place at a time, **OK** or **BACK** again to drop it — the site saves the
  new order, so it is set-once. BACK always gets you out of drag mode (and a drag
  whose row disappears frees itself instead of trapping the remote), and
  settings-style rows with toggles/inputs are never treated as draggable. Turn
  it back off for plain navigation; it only ever touches
  rows that look draggable. If OK still does nothing on the server list, Leo now
  tells you why: a pill at the bottom reads “Leo drag: no handle recognised on …”
  followed by the element it was looking at. Read me that pill text (a photo is
  fine) — it names the exact element Leo failed to recognise.
- **Stretch video to fill screen: off** (the default) — the Leo player
  matches the site's picture shape by default, black bars and all. Turn
  this on if you would rather have the picture stretch/crop to fill the
  whole screen with no bars.
- **Reduce animations: on** (the default) — flattens CSS animation and
  transitions, which a small TV GPU otherwise spends its time compositing.
  Try it off if a site's loading spinner or carousel behaves oddly.

The biggest speed lever of all is still the engine: keep **Android System
WebView** updated in the Play Store. Leo cannot update another app for you.

### The photograph that helps most

Open **Diagnostics** and take one photo of the screen. The report is long, so
**press the down arrow on the remote to scroll** — the top block is the one
that matters, and it is plain English:

```
SUMMARY
Web browser : OK (com.google.android.webview 122.0.6261.119)
Video        : 1080p hardware decode OK
Memory       : 2048 MB total, 812 MB free
Profile      : Balanced
DRM          : L1 (full HD possible)
```

Scroll down if you want the rest — a photo of the whole report is even better, but
**the SUMMARY block alone is enough**.

### What this build fixes — check these first

| # | Check | How | Should look like |
|---|---|---|---|
| 1 | **Settings scrolls both ways** | **MENU → Settings**, then keep pressing **DOWN** | The list follows the highlight down to the last toggle (*Leo player for streams*); **UP** scrolls back. Every setting is reachable |
| 2 | **The Leo player shows the picture** | Play a film and let Leo take over | Picture **and** sound together, in the film's own shape with black bars where needed — the same aspect ratio the site's player shows. The built-in player now recovers like the site's does: if the stream hiccups mid-film (a brief "Recovering the stream…" message), it skips a little way forward (and re-fetches the stream if that isn't enough) and carries on instead of quitting. If it ever freezes on that message instead, press RIGHT once to seek forward — and tell me, because that tells me which cure works on your TV. Only if it truly can't play does it hand you straight back to the site's player — you may glimpse "Couldn't play this stream" — at the same spot, and it will not grab that film again. Switching servers in the
site's own player after stepping back: Leo's next takeover now uses the **new**
server's stream (e.g. Nebula 1080p), not the old one. And stepping back out of
Leo's player on purpose now **stays** out — Leo will not grab the film again on
its own; press **Leo player: retry** in the toolbar (MENU) whenever you want it
to take over the currently playing stream, which it then does immediately. If the picture plays silent without that message, photograph the top of Diagnostics: the player logs its track choices (and languages) there on every start. Any key shows seek/volume/time — **hold** LEFT/RIGHT and the seek accelerates (10s taps, then bigger skips the longer you hold) — they tuck away, BACK returns to the page, and the site's player resumes the film exactly where Leo's left off (never from the start). When the film has more than one audio language, Leo's player
now picks the same language the site's player is using (Leo reads it from the page
address and the stream requests). **Subtitles** come with it too: Leo takes the
subtitle tracks the site's player declares — the one the site is showing, or the
first in your language, starts on — and **INFO** in the Leo player cycles through
them and off. If subtitles still don't appear, photograph the top of Diagnostics:
the player's “ready” line now ends with `subs … cand=N pref=M`, which says how many
subtitle tracks Leo was handed and whether one got selected. For a series, an
**“Up next episode…”** pill appears near the credits (like the site's ~98% button)
and the next episode starts by itself at the end (BACK cancels the advance); at a
season finale it tries the next season's first episode, and at the very end of a
series it shows “No more episodes” and stops — single movies simply end and never
autoplay. **Also watch in the site's own player:** if the sound ever dies while the picture carries on (the known Light-server glitch), Leo should quietly skip ahead about 10 seconds within ~15 seconds and the sound comes back — please tell me whether it does. Diagnostics will say "site player audio stall" when it fires |
| 3 | **No black page on launch** | Close Leo completely, open it again; then try **Reload** | The page appears on its own — no D-pad press needed to wake it |
| 4 | **Site-player controls stay put** | If the film plays in the *site's* player, walk slowly to the servers icon | The controls stay visible while you choose, instead of fading out half-way |
| 5 | **Navigation is still good** | Home page rows; open a film, flip between Play and the vote buttons | LEFT/RIGHT stays in the row; UP/DOWN flips back and forth reversibly |

Checks 2 and 4 matter most. If the Leo player still misbehaves — picture without
sound, or sound without picture — photograph the player screen (it prints a message
when a stream fails) and the top of Diagnostics, which now records which tracks the
player selected. That line tells me exactly what to fix next.

---

## 3. What to send back

1. **A photo of the Diagnostics SUMMARY** (and the TV's model name if you can see it:
   Settings → About, or the sticker on the back of the set).
2. **Your watch list is no longer needed** — add your sites under *My sites* on the
   TV itself and send me a photo of that screen if you want them to be the defaults.
3. **What worked and what did not:**
   - Did Diagnostics finish, and did the down arrow scroll it?
   - Did Cinejoy render? If it was blank, did **Safety checks: off** or
     **Site layout: Desktop** change anything? Say which one you tried.
   - Did ENTER in the URL field load the page?
   - Did Leo open straight on Cinejoy?
   - Did a video play? Full screen? With sound? Did it stutter?
   - Did anything crash, show a black screen, or freeze?
4. **How the TV felt**: sluggish, warm to the touch after a few minutes, or fine?
5. **What is on the TV already**: the stock browser's speed on the same site is the
   baseline to beat.

---

## 4. What this build does not do yet

This is the M0 foundation build. It is deliberately small so the fundamentals can be
verified on your hardware first:

| Not yet | Planned for |
|---|---|
| A downloads list inside Leo (downloads go to the TV's own Downloads folder) | M2 |
| Fullscreen video polish, subtitles, resume position | M2 |
| The native player for direct `.m3u8` / `.mpd` links | M2 |
| "Continue watching" | M4 |

An on-screen keyboard of our own is **not** planned — the TV already has one that
works with the remote, and Leo uses it.

If something is broken, that is exactly what this build is for — finding it now is
much cheaper than finding it after all of the above exists.

---

## 5. If something goes wrong on the TV

- **App won't install:** the TV may be below Android 11 (Leo needs Android 11 / API 30
  or newer). Some TVs also block third-party APKs entirely — check Settings → Security.
- **App installs but shows a black browser:** press BACK and reopen; if the start page
  never appears, photograph the Diagnostics screen — that will show whether the device
  has a WebView at all.
- **"App not installed" / signature error:** an older Leo build with a different
  signature may still be present. Uninstall it first, then install again.
- **Nothing happens on the remote:** some TV remotes need the app to be launched from
  the app row first; after that, D-pad and OK work everywhere in Leo.

### If Leo shows a red "Something went wrong" screen

This build does not disappear silently any more. If something fails, Leo shows the
technical detail on screen instead of closing:

1. Press **Copy** to put the details on the clipboard.
2. Press **Close** to leave the screen.
3. Open **Diagnostics** — the same details are printed at the very top, under
   "Last failure".
4. **Photograph that screen** and send it to me. That is all I need to fix it.

If the crash screen does not appear but the app still closes itself, open
**Diagnostics** and photograph it anyway — anything recorded before the crash is
printed there too.
