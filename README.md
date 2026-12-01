# Video Player

A Fabric mod for Minecraft 1.21.11 that plays local videos and web pages on
block faces, around the sky, or in an on-screen window.

## Install

Put `Video-Player-<version>.jar` and Fabric API in the instance's `mods`
folder.

- **Local files** need FFmpeg (and FFprobe, for seeking) installed, or its
  full path set in the settings.
- **Web links** (YouTube, Twitch, any site) need
  [MCEF Modern](https://modrinth.com/mod/mcef-modern) 0.3.3 or newer for
  1.21.11. It embeds Chromium; the first time a link is opened it downloads
  Chromium (a large download) into `config/mcef-modern`. Without MCEF Modern
  the mod still loads and plays local files.

### What plays in the browser

MCEF Modern's Chromium is a standard open-source build. Sites that use
open codecs (VP9, AV1, Opus), such as YouTube, play. Sites that only serve
H.264/AAC (often Twitch) or that need Widevine DRM (Netflix, Disney+, Prime
Video, and other paid movie services) usually do not play: the page loads but
the video stays black or shows an error.

## Use

- **F7** or **/video** opens the settings. **F8** pauses/resumes. **F9** or
  **/video browser** opens the browser. **F10** opens Watch Together. All keys
  can be changed in Options > Controls > Video Player.
- The settings are in four tabs: **Video** (what to play, browser, display
  mode, resolution, frame rate, loop, FFmpeg), **Placement** (block-screen
  corners, sky tiles, window position), **Audio** and **Kill Video**. The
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
- **Fill Video** (on by default) stretches the page's main video over the
  whole picture and hides the rest of the site, including players inside
  embedded frames. It is paused while the browser screen is open, so the page
  looks normal while you browse.
- **Display**: Blocks (look at a block face and press Set Corner A, then the
  opposite corner and Set Corner B), Skybox, or Screen (an on-screen window).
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

- Connect with the address and, the first time, the access code you were
  given.
- Create a room (public, or private with a password) or join one from the
  list. The creator leads it.
- The leader plays a web link as usual (Video tab or the browser). Everyone in
  the room loads it, along with the leader's display mode, block-screen
  corners, sky tiles and Fill Video. Volume, hearing range and window position
  stay personal.
- Members follow the leader's play, pause and seeks. Small drift is corrected
  by playing a little faster or slower, and large drift by seeking.
- When the leader starts a new video (or presses **Start together**), the room
  waits, paused, until every member has buffered at least 5 seconds (or 20
  seconds pass), then starts together.
- Members can't play, pause or browse on their own while in a room; leaving
  the room gives control back.

Block-screen corners are world coordinates, so the screen appears in the same
place only for people in the same world or server.

Commands: `/video`, `/video play`, `/video pause`, `/video stop`,
`/video corner a`, `/video corner b`, `/video clear`, `/video window`,
`/video browser`, `/video room`, `/video file <link or path>`.

Settings are saved in `config/videoplayer.json`.

## Build

Requires Java 21. Run `./gradlew build` (`gradlew.bat build` on Windows).
The jar is written to `build/libs/`. MCEF Modern is compiled against but not
bundled.
