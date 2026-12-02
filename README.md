# Emperium Media Player

A Fabric mod for Minecraft 1.21.11 that plays local videos and web pages on
block faces, around the sky, or in an on-screen window.

> **Online features need an access code.** Watch Together (shared rooms) only
> works with a personal access code from whoever runs your group's room
> server. Everything else (local videos, the built-in browser, block screens,
> the skybox and the on-screen window) works on its own, with no code and no
> account.

## Install

Put `Emperium-Media-Player-<version>.jar` and Fabric API (0.141.3 or newer) in the
instance's `mods` folder. That's all.

- **Web links** (YouTube, Twitch, any site) use
  [MCEF Modern](https://modrinth.com/mod/mcef-modern), which is **bundled
  inside the jar**. The first time a link is opened it downloads Chromium (a
  large download) into `config/mcef-modern`. To use a newer MCEF Modern, put
  it in `mods`; Fabric picks the newest. MCEF Modern is LGPL-2.1; its license
  and source links are in the jar under `videoplayer/`.
- **Local files** need FFmpeg (and FFprobe, for seeking) installed, or its
  full path set in the settings.

### What plays in the browser

MCEF Modern's Chromium is a standard open-source build. Sites that use
open codecs (VP9, AV1, Opus), such as YouTube, play. Sites that only serve
H.264/AAC (often Twitch) or that need Widevine DRM (Netflix, Disney+, Prime
Video, and other paid movie services) usually do not play: the page loads but
the video stays black or shows an error.

## Use

- **F7** or **/video** opens the settings. **F8** pauses/resumes. **F9** or
  **/video browser** opens the browser. **F10** opens Watch Together. All keys
  can be changed in Options > Controls > Emperium Media Player.
- The settings are in four tabs: **Video** (what to play, browser, display
  mode, resolution, frame rate, loop, FFmpeg), **Placement** (block screen,
  sky tiles, window position), **Audio** and **Kill Video**. The
  status and Play / Pause / Stop / Done stay at the bottom on every tab, every
  option has a tooltip, and options that do not apply to the current display
  mode are greyed out.
- **What to play**: a web link, an absolute path, or a path inside
  `<instance>/videoplayer/media`. **Browse...** lists the media folder
  (double-click a video to choose it).
- **Browser**: **Open Browser...** shows the page full screen with an address
  bar (type a link or search terms), back, forward and reload. Mouse and
  keyboard go to the page, so you can log in, search and pick a video. Close
  it with Done or Esc: the page keeps playing on the block screen, skybox or
  window, and its address becomes the video setting. Logins are kept between
  sessions.
- The built-in browser draws in software by default, which avoids crashes
  on some graphics setups. To try GPU acceleration, set `browserGpu` to `true`
  in `config/videoplayer.json` and restart the game.
- **Fill Video** (on by default) stretches the page's main video over the
  whole picture and hides the rest of the site, including players inside
  embedded frames. It is paused while the browser screen is open, so the page
  looks normal while you browse.
- **Display**: Blocks, Skybox, or Screen (an on-screen window).
- **Block screen**: mark opposite corners of where the screen should go with
  two markers on the same wall, floor or ceiling. A marker is a sign (any kind)
  with a line that says **EMP**, or an item frame (plain or glow) holding an
  enchanted golden apple (any name); you can mix the two. The video fills the
  rectangle between them and covers the markers. If several pairs are around,
  the nearest one is used; screens larger than 64 blocks on a side are ignored.
  The mod never saves, shows or sends coordinates.
- **Move Window...** (or `/video window`): drag the Screen-mode window to move
  it, scroll or use Smaller/Bigger to resize it, arrow keys to nudge it. In
  the pause menu and chat the window shows a scrub bar for seeking (not for
  live streams).
- **Audio**: block screens play directional sound that fades with distance,
  for local files and web pages alike (web audio is routed through the page's
  Web Audio). Skybox and window videos play at full volume.
- **Resolution**: local files decode at the chosen size; web pages render at
  that size but at least 854x480. **Frame Rate** also caps the browser's
  frame rate.
- **Play On Kill** preloads the video (or page) paused at its start and shows
  it for the Show For time after you kill a player.

## Watch Together

Rooms let a group watch the same web video in sync. Open them with **F10**,
`/video room`, or **Together** in the Video tab.

**You need an access code to use rooms.** There is no public server and no
sign-up: rooms run on a server that someone in your group hosts, and only
people they give an access code to can get in. Ask that person for one. Codes
are personal and normally work for one computer, so don't share yours; if you
need to use another computer, ask for another code. Without a code, Together just
shows the access-code field and nothing else in the mod is affected.

- Paste the access code you were given (it starts with `VP1-`). You only need it
  once: after that, opening Together connects automatically.
- The connection is encrypted, and your mod only accepts the server named in
  the access code.
- **Room nickname** sets the name others see; blank uses your Minecraft name.
- **Use Tor** (optional) connects through Tor, if you run Tor or the Tor
  Browser. Nobody needs it to join.
- Create a room (public, or private with a password) or join one from the
  list. The creator leads it.
- The leader plays a web link as usual (Video tab or the browser). Everyone in
  the room loads it, along with the leader's display mode, sky tiles and Fill
  Video. Each member's block screen is the marker pair nearest to them.
  Volume, hearing range and window position stay personal.
- Members follow the leader's play, pause and seeks. Small drift is corrected
  by playing a little faster or slower, and large drift by seeking.
- When the leader starts a new video (or presses **Start together**), the room
  waits, paused, until every member has buffered at least 5 seconds (or 20
  seconds pass), then starts together.
- Members can't play, pause or browse on their own while in a room; leaving
  the room gives control back.
- Members only open `https` links from allowed sites: YouTube, Twitch, Vimeo
  and Dailymotion by default (`roomAllowedSites` in `config/videoplayer.json`).
  Other links are refused, so a leader can't send everyone to an arbitrary page.
- **Unknown websites** (`/video unsafe`): after a warning you must acknowledge,
  this lets rooms open sites that aren't on the trusted list. A leader can only
  share such a site when the leader and every member have it on; anyone who
  hasn't is listed to the leader, and their own game refuses the site anyway.
  Local network addresses are always blocked. The member list marks who has it
  on with `[any site]`. Run `/video unsafe` again to turn it off.

A block screen only shows for people who are in the same world or server as
its markers.

Commands: `/video`, `/video play`, `/video pause`, `/video stop`,
`/video window`,
`/video browser`, `/video room`, `/video unsafe`, `/video file <link or path>`.

Settings are saved in `config/videoplayer.json`.

## Privacy

### Your IP address is safe

- **Other players never see it.** In a room, everyone's game talks only to the
  room server. Nothing your game sends contains your IP address, and the room
  server never passes addresses on to anyone.
- **The room server doesn't record IP addresses.** The connection is
  encrypted end to end, and your mod only talks to the exact server named in
  your access code, so nobody in between can read it or pretend to be the
  server. (As with any internet connection, the network the server runs on can
  see which addresses connect, but not what is said.)
- **Want the room server not to see your IP at all?** Turn on **Use Tor** in
  Together (needs Tor or the Tor Browser running). It's optional.
- **A room leader can't use a link to find your IP.** In a room, your game
  only opens `https` links from trusted sites (YouTube, Twitch, Vimeo,
  Dailymotion by default) and refuses anything else, so nobody can send you to
  a page that records visitors. The exception is if you turn on **unknown
  websites** (`/video unsafe`): then any site the leader opens can see your IP.
- **As in any browser**, the video site you watch (for example YouTube) sees
  your IP while it streams the video to you, and the first time the built-in
  browser starts it downloads Chromium from public download servers.

### What a room gets from you

- Your room nickname (your Minecraft name if you leave it blank).
- An anonymous ID for this computer, so you stay signed in. It reveals nothing
  about your computer and is different for every server.
- If you lead the room: the link and title of what's playing, and the display
  mode, sky tiles and Fill Video setting.
- Playback status: playing or paused, how far into the video, and how much has
  loaded.

Nothing else: no coordinates, no world or Minecraft server details, no files.

### Coordinates are never a factor

Block screens are found from the markers in your own game (signs that say EMP
or item frames holding an enchanted golden apple), not from coordinates.
Positions are only used inside your own game to draw the screen where the
markers are and to fade its sound with distance. They are never saved, never
shown, and never sent anywhere. Rooms don't share locations at all: each
player's game finds the markers near them.

## Build the jar yourself

You don't have to trust a jar someone sends you: you can build the exact same
one from this source code.

### What you need

- **A Java 21 JDK** (the development kit, not just a runtime). Any build works,
  for example [Eclipse Temurin 21](https://adoptium.net/temurin/releases/?version=21).
  Check with `java -version`, which should print `21`.
- **Git**, to download the source (or use the repository's "Download ZIP"
  button and unzip it).
- An internet connection for the first build. Nothing else: Gradle, Minecraft
  and every library are downloaded automatically.

### Steps

1. Download the source and open a terminal in its folder:
   ```bash
   git clone <this repository's URL>
   cd video-player-mod
   ```
2. Build:
   - Linux / macOS: `./gradlew build`
   - Windows: `gradlew.bat build`

   The first build takes a few minutes while it downloads Gradle, Minecraft
   and the libraries; later builds take seconds. It ends with
   `BUILD SUCCESSFUL`.
3. The jar is `build/libs/Emperium-Media-Player-<version>.jar`, with MCEF
   Modern already inside. Copy it into your instance's `mods` folder (remove
   any older Emperium Media Player or Video Player jar first).

**If it fails:**
- *"Unsupported class file major version"* or a Java version error: Gradle
  found the wrong Java. Set `JAVA_HOME` to your Java 21 JDK and try again.
- *"Could not resolve"* or download errors: check your internet connection
  and run the build again; downloads resume.
- To start completely fresh: `./gradlew clean build`.

The Gradle download itself is checked against a pinned SHA-256 checksum
(`gradle/wrapper/gradle-wrapper.properties`), so a tampered Gradle is refused.

## Check that it's safe yourself

### 1. Compare checksums

Builds are reproducible: the same source gives a byte-for-byte identical jar.
Build it yourself (above) and compare your jar's SHA-256 with the jar you were
given:

- Linux: `sha256sum Emperium-Media-Player-<version>.jar`
- macOS: `shasum -a 256 Emperium-Media-Player-<version>.jar`
- Windows (PowerShell): `Get-FileHash Emperium-Media-Player-<version>.jar`

The same version built with Java 21 should give the same checksum. If yours
differs (a very different JDK can compile slightly differently), compare the
contents instead (step 3).

### 2. Check that the bundled MCEF Modern is the official one

The jar carries MCEF Modern 0.3.3 unchanged. Its published SHA-256 is:

```
5d7b0da06c97085fde4f76bc1b98fe2765a270a006dd8b37d903bd479eb27dda
```

Extract it and compare (Linux/macOS):

```bash
unzip -p Emperium-Media-Player-<version>.jar \
  META-INF/jars/mcef-modern-0.3.3+mc1.21.11.jcef146.0.10.jar | sha256sum
```

On Windows, open the jar with 7-Zip, extract that file from `META-INF/jars/`,
and run `Get-FileHash` on it.

### 3. See what's inside

```bash
unzip -l Emperium-Media-Player-<version>.jar
```

You should only see: compiled classes under `me/bright/videoplayer/`, the
in-page script `videoplayer/web/agent.js`, the language file
(`assets/videoplayer/lang/en_us.json`), the mod's info file
(`fabric.mod.json`), the mixin config, `META-INF/MANIFEST.MF`, the
third-party notice and license texts under `videoplayer/`, and the MCEF Modern
jar in `META-INF/jars/`. No other programs are bundled.

### 4. Read the parts that matter

| What | Where in the source |
|---|---|
| Everything sent to a room (two message types) | `together/RoomMessages.java`, and the `client.send` calls in `together/WatchTogether.java` |
| The connection: encryption, certificate pin, optional Tor | `together/IrcClient.java` |
| Which links rooms may open, and local-network blocking | `together/RoomLinks.java` |
| Access codes | `together/Invite.java` |
| The anonymous computer ID | `together/Hwid.java` |
| Screen markers (no coordinates saved or sent) | `ScreenMarkers.java` |
| The script run inside web pages (finds the video, volume, Fill Video) | `src/main/resources/videoplayer/web/agent.js` |
| Chromium start-up settings | `mixin/McefStartupMixin.java` |
| Local video files (runs your system's FFmpeg) | `media/VideoPlayback.java` |

Java files are under `src/main/java/me/bright/videoplayer/`.

### 5. Know what it connects to

You can watch this with any network monitor (Wireshark; Resource Monitor's
Network tab on Windows; `ss -tpn` on Linux).

- **The room server named in your access code**, only after you open
  Together, and until you press Disconnect or quit the game.
- **Web pages** that you, or a room leader, open in the built-in browser.
- **On the browser's first start**, MCEF Modern downloads Chromium from
  `github.com` (jcefmaven releases) or `repo.maven.apache.org`. Like any
  browser, Chromium can also make its own background requests for components
  it needs.

Nothing else: no analytics, no telemetry, no update checks. Local video files
are read from your disk by FFmpeg and never uploaded.
