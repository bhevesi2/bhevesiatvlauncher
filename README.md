# Magnus Atrium

The launcher of the Magnus family (repository and package name unchanged: `bhevesiatvlauncher`,
`hu.otthon.launcher`, or the TVs would take it for a new app). Its mark: five organ pipes that make a
house, the door lit. After a start of the TV the name shows for a moment and the door opens onto the
home screen (`home/Opening`); any button skips it.

Letisztult, gyors kezdőképernyő (launcher) Android TV-re, a Sony AG8-ra (Android 9, 1920×1080, 960×540 dp) méretezve.

- Óra, dátum, napszak szerint változó háttér (hajnal / nappal / alkony / éjszaka, a valódi napkeltéhez és napnyugtához igazítva)
- Kedvencek sor (6 app), „Minden app” lista. Hosszan nyomott OK vagy Menü gomb: áthelyezés, eltávolítás, hozzáadás
- Home Assistant: állapotchipek, „Most szól” kártya, jelenetgombok (opcionális)
- OLED-kímélés: a statikus elemek percenként néhány pixellel elmozdulnak
- Nincs reklám, nincs ajánlás, nincs telemetria, nincs külső függőség

## Fordítás

A GitHub Actions minden `main`-re küldött commitnál lefordítja és kiadja az APK-t:
`https://github.com/bhevesi2/bhevesiatvlauncher/releases/latest/download/launcher.apk`

Az aláíró kulcs nincs a repóban: a GitHub-build a repó titkaiból veszi (`SIGNING_KEYSTORE_B64`,
`SIGNING_PASSWORD`). A kulcs biztonsági másolatát a tulajdonos őrzi; nélküle a tévék csak
újratelepítéssel kapnának új verziót. Csak saját telepítésre szolgál.

## Settings

Everything is edited on the TV: the quick settings (the button with the launcher's own mark) open the launcher settings.
Entities are chosen from a searchable list loaded from Home Assistant.

The menu has four groups; what is set once, if ever, is one level down:

| Group | Entry | What is in it |
|---|---|---|
| Screen | Home screen and look | Wallpapers, darkening, favorites row, corner buttons, quick actions, status bar, clock and weather, recommendations; Rarely needed: Now playing and Continue cards, tiles (Standard/Live), inputs, wallpapers from a network folder, motion, OLED, animals, Christmas |
| Content | Films, Music, Photos, Games | What each of them reads and how it shows |
| At home | Smart home | Home Assistant connection, dashboard, cameras and pop-ups, Today panel, notifications, quick settings lights |
| | Kids profile | Switch to it, profiles (names, pictures, PIN), allowed apps, app lock, time |
| This TV | Remote | Colour buttons, gear button, volume buttons |
| | Storage | Every folder the launcher reads |
| | System and about | Updates, Home button, ADB, memory tier, language, error log, shortcuts, version, sources |

Connected to a Magnus server, the TV shares its profiles (Settings › Music › Magnus › Shared profiles):
the profile picker shows everybody who has one there, and one of them can be the kids profile, whose
name and picture are then the same on both sides, wherever they are changed. What the kids may do
(apps, films, time, PIN) stays on the TV, and every other profile opens with the grown-ups' PIN.
Without the server the last known profiles stay; a choice or a change made then reaches it later.

How the page works: ▶ from the menu goes to the page's first row, ▲ ▼ stop at either end of a
column instead of jumping over to the other one, ◀ goes back to the menu; a row with an arrow
opens a page one level down; up to four choices are a
row of segments changed with ◀ ▶, more open a page of their own with the chosen one marked. What
the row under the cursor is for shows at the bottom of the page. In every list (favorites,
statuses, quick actions, cameras, allowed apps, dashboard sections, corner buttons) OK on an item
shows what can be done with it; Move picks it up, ▲ ▼ carry it, OK puts it down and Back puts it
back. Rarely needed, technical rows are under Advanced, closed. The home screen also opens the
settings straight at a page: `page` (home, media, music, photos, games, smart, kids, remote, storage, system; look and about still find their rows) and
`sub` (buttons, favorites, status, scenes, nowplaying, inputs, reco, clock, rare, ha, dashboard, today, notify,
cameras, qlights, kidsapps) as intent extras.

On the home screen itself, Hold OK on a corner button, the status bar or a quick action opens a
small menu: Move (◀ ▶ carry it, OK puts it down), Move to the other corner, Remove from the home
screen, Add a button here, Settings for this (straight to its page) and Arrange the buttons. The
error log is under System › Error log.

Settings › Smart home › Connection › Use Home Assistant is the main switch (`ha_on`). Off, the launcher
works on its own, for a TV in a home without Home Assistant: no dashboard, cameras, Today panel,
quick actions, chips, Now playing card, camera pop-ups or colour buttons. Their settings are kept
for when it is switched on again. Changing the Home button and installing updates from Settings
go through Home Assistant's ADB integration, so on such a TV use `home-button.bat` and
`update.bat` on the PC instead.

The settings are stored in `/sdcard/Android/data/hu.otthon.launcher/files/config.json`, which can
also be written over ADB. Main keys: `ha_url`, `ha_token`, `lat`, `lon`, `background`, `dim`,
`status`, `scenes`, `cameras` (lists of `{ "entity", "label" }`), `now_playing`, `inputs_hidden`,
`input_names`, and `dashboard`. The Home Assistant token and the network folder's password do not
stay in this file: the launcher moves them into its own storage (which other apps cannot read)
the next time it reads the settings, and writes the file without them. There they are sealed
(AES-256-GCM, `secrets.json` holds only the IV and the ciphertext) with a key made in the TV's
Android keystore, which cannot be read out; a file written in plain text by an older launcher is
sealed the first time it is read. The kids profile's PIN and the private key the launcher uses
for ADB on the TV itself are kept sealed the same way. The token is sent to the Home Assistant
server only: a picture whose address points anywhere else (another host, port or scheme, or an
address with a user part) is fetched without it. Nothing of the app's storage goes into Android's backups or to a
new TV set up from this one (`allowBackup="false"`, `data_extraction_rules.xml`); settings move
between TVs through `config.json` and the Carry file. Writing them into the
file again (a new token over ADB, say) works the same way. The file is written whole or not at
all, and the last good one is kept as `config.json.bak`:

```json
"dashboard": {
  "weather": "weather.home",
  "sections": [
    { "title": "Pool", "hide_when": "input_boolean.pool_winterized",
      "items": [ { "entity": "switch.pool_pump", "label": "Pump" },
                 { "entity": "input_select.mode", "label": "Mode", "ro": true } ] }
  ]
}
```

Everything that can be switched from the TV is collected in a "Switches" block; the rest of each
section is shown as status tiles. A `device_tracker` of a car (in a section called Cars, or named
like one) becomes a card with the car's picture, and the entities listed after it, up to the next
tracker, are shown on that card. The picture is the tracker's own entity picture or an image
entity named after the car; `"picture": "image.my_car"` (or a camera, or a URL) on the tracker
item overrides it.

The dashboard draws every other entity as a tile: numbers with a curve of their last 24 hours,
percentages with a level bar, everything else with a badge that lights up while it is on, open or
home. The first entity of a section becomes a tall tile when it is a thermostat (a dial), a power
sensor (a big curve), a selector, an alarm panel or a vacuum.

On the dashboard, OK toggles switches, lights and helpers, runs scenes and scripts, and opens
statistics (history chart) for everything else; holding OK always opens statistics. `"ro": true`
makes an item display-only. A section with `hide_when` disappears while that entity is `on`.

### Home Assistant's own dashboards

Settings › Dashboard › Dashboard chooses, per TV (kept in the TV's own preferences, not in
`config.json`), what the Dashboard button opens: the built-in dashboard above, or any of Home
Assistant's dashboards. A Home Assistant dashboard is drawn natively (`LovelaceActivity`), not in a
web view: the views are tabs along the top (subviews open from navigate actions, Back returns),
sections views keep Home Assistant's grid (12 columns per section, rows of a fixed height, dense
placement; up to `max_columns`, as many as fit the TV), masonry and panel views their own shapes.
The configuration comes over the WebSocket API (`lovelace/config`) and is kept in the app's files,
so the dashboard shows at once and is redrawn when Home Assistant has a newer one.

Live: states over `subscribe_entities` (only the dashboard's entities), templates (markdown, Mushroom
template cards and chips, Bubble Card's `state_content`, templated colours and icons) over
`render_template`, weather over `weather/subscribe_forecast`, to-do lists over `todo/item/list`;
actions go back as `call_service` (REST when the link is down). Home Assistant's own icons
(`frontend/get_icons`, the Material Design Icons font in `assets/mdi`, Pictogrammers Free
License), state words in the launcher's language (`frontend/get_translations`) and display
precision (entity registry) are asked for once a day.

Cards: tile (with its features: toggle, brightness, colour temperature, cover buttons and position,
fan speed, volume, media buttons, HVAC modes, presets, select options, numeric input, target
temperature and humidity, vacuum and lawn mower commands, lock commands, alarm modes, trend graph,
bar gauge), button, heading with badges, markdown (with `<ha-icon>`), entities (with sections,
dividers, buttons, conditional rows), glance, entity, sensor, gauge, light, thermostat, humidifier,
media control, picture-entity / picture / picture-glance (cameras refresh every 10 s), weather
forecast, to-do list, history and statistics graphs (curves), alarm panel, vertical and horizontal
stacks, grid, conditional; view badges; Mushroom template, entity-type, title and chips cards;
Bubble Card buttons, sliders, separators, horizontal button stacks and pop-ups (opened by `#hash`
navigation). Visibility rules (state, numeric_state, screen, and/or/not) are followed. Maps, web
pages, the energy panels, logbook and unknown custom cards are left out; `card_mod` styles are
ignored.

On the TV, OK runs a card's tap action (where Home Assistant would toggle from the icon, OK
toggles); Hold OK runs the hold action, or opens the details: the entity's controls by kind, and
for numbers the last day's curve. Confirmations are asked for; locks and garage doors or gates
toggled without an action of their own ask too. Sliders move with Left and Right and send the
value a moment after the last press.

- `background`: `asset:<name>` (photo sets bundled in the APK), `foto:<name>` (your own photos in
  `files/backgrounds/<name>/hajnal.jpg`, `nappal.jpg`, `alkony.jpg`, `ejszaka.jpg`), or the
  built-in illustrations `alpine` and `hills`. A set may hold several pictures per time of day
  (`hajnal.jpg`, `hajnal2.jpg`, `hajnal3.jpg` ...): they take turns, a new one every hour.

## Staying up

An error on the main thread that does not break a screen being opened or drawn (a Home Assistant
answer that went missing, a callback that did not expect it) is written down and the launcher
goes on; background work (`Bg.run`) never stops it either. A real crash is written down too, and
when a launcher screen was in front the launcher starts again by itself, at most three times in
ten minutes. A crash outside the app's code (the graphics driver running out of memory kills the
process outright) is noticed when the process starts again: a launcher screen was in front and
never left, so it is written down and the launcher comes back, within the same allowance. A TV
whose graphics memory runs out can be given plainer graphics with
`"lite_graphics": true` in its settings file (panels without the landscape, the critters at
quarter size); off by default, the 2 GB Sony copes with the full look. Everything goes to `files/crashes.log` (also under `Android/data/hu.otthon.launcher/
files/` for ADB); the last crash is shown on the home screen the next time it opens, and
the log is under System › Error log, so a TV without ADB or Home Assistant can show it too.

## Language

English by default; Settings › System and about › Language switches the launcher to Hungarian
(`"language": "hu"` in config.json). The texts are written in English in the code; `Lang.kt` holds
their Hungarian, whole texts and patterns for texts with names and numbers in them. Every text
view the launcher makes (`label`) translates what is set on it, so a new English text simply
shows in English until its Hungarian is added there. Dates follow the language too.

## Background photos

The `matterhorn` and `city` sets live in `app/src/main/assets/backgrounds/` (fetched with `tools/fetch_backgrounds.py`) and come from Unsplash, under the Unsplash License:

| Phase | Photo |
|---|---|
| Dawn | Ilia Bronskiy – Matterhorn at sunrise, Zermatt (`7bYsjkMTqpw`) |
| Day | Luke Tanis – Matterhorn reflection, Zermatt (`qnPEmE8M1c4`) |
| Dusk | Marc Wieland – Swiss alpine lake at dusk (`1Kcgpq1ap9E`) |
| Night | Pascal Debrunner – Milky Way with Matterhorn (`xu9ck-3xTvI`) |

Landscapes set (several pictures per time of day, a new one every hour): Alessio Soggetti,
Boris Baldinger, Colin Lloyd (dawn); Christopher Politano, Tobias Keller, Josef Stepanek,
John O'Nolan (day); Simon Berger, Craig Melville, Alexander Slash (dusk); Benjamin Voros,
Vincent Guth, Colin Watts, Joshua Kettle (night).

City set: Ahmed Nishaath – Dalian at sunrise (`Z0JVfNqv2VE`), Adrian Newell – Houston skyline
(`oXoQ5nKUd5o`), Arto Marttinen – Tokyo at sunset (`6xh7H5tWj9c`), Andrea De Santis – London at
night (`bGWu7lcoZqY`).

To swap photos, edit `tools/backgrounds.txt` (set, phase, images.unsplash.com photo path), run `python tools/fetch_backgrounds.py` (needs Pillow) and commit the new files.
Your own photos can also be placed on the TV in `files/backgrounds/<name>/hajnal|nappal|alkony|ejszaka.jpg`.

## Music

On the "Now playing" card of the home screen OK plays or pauses, and holding OK opens the Music panel: every Roon zone in Home
Assistant with what it is playing (found with `integration_entities('roon')`, which needs an
administrator's token; otherwise the players that are playing right now are listed). Moving over a
zone shows it large on the left with previous / play-pause / next, which the remote's own media
keys also control; OK on a zone puts it on the home screen card. The card only shows while its
zone is playing or paused; the panel is also under Settings › Home screen › Music zones.

## Folders and moving favourites

All apps shows the favorites, the folders and the other apps; Search finds one by name. Hold OK on an app › Add to folder puts it into a folder (an existing one or
a new one, named on the TV's keyboard). Folders come first on that screen; an app in a folder is
listed only inside it (OK on the folder opens it, Back returns). Hold OK on a folder: add it to the
favourites, rename it, delete it (its apps stay). On the favourites row a folder opens its apps in a
row just above the favourites; Back, or leaving that row, closes it. Folders are kept in the
launcher's preferences (`folders`) and move with the settings ([Carry]).

Hold OK on a favourite › Move works as on Google TV home: the tile lifts and shows ◀ ▶, the arrows
move it along the row, OK (or Back) puts it down and keeps the order.

## What is kept where

The TV's own storage is small flash memory that wears out with writing. On it stay only the app,
its settings and sign-ins, the list of the films (`media.db`), a few small lists needed to start,
and the games copied to the TV with their saves; they are written only when something changed.
Everything the launcher downloads or makes goes to the NAS, into the hidden `.meta` folder of the
first film share that can be written (`media/NasStore.kt`): film pictures, pictures made from
frames, preview pictures, stories of artists, the recommendations' pictures, game covers, subtitles
that did not fit beside their film, the player's log. Keys and passwords never go there. While the
NAS is away, or its user may not write, nothing is kept: things stay in memory and are fetched
again. What earlier versions left on the TV is moved to the NAS and deleted (`media/OldFiles.kt`).
Settings › Storage shows how much is on the TV and where the rest is kept.

## Film library ("Filmtár")

The film button on the home screen (once a source is set) opens a library of the films and
series in folders on the NAS (Windows/SMB shares, as many as needed) and on USB drives plugged
into the TV. Settings › Library: add a NAS folder (address, share, folder, user; the password is
kept with the other secrets on the TV), add USB drives (the launcher needs the "all files"
permission: `appops set hu.otthon.launcher MANAGE_EXTERNAL_STORAGE allow`), the TMDB key
(themoviedb.org › Settings › API; kept on the TV only), look through the folders now.

The files are read from their names (title and year, or series and SxxEyy; a series' folder gives
the title of bare SxxEyy files), then looked up on TMDB (Hungarian title and story, falling back to
English, poster, backdrop, cast, genres, episode names and pictures). Kept in `media.db`; the
pictures on the NAS (see "What is kept where"). The folders are looked through again every six hours when the library
is opened (or from Settings).

The library: the chosen title's backdrop behind its data; rows of posters (Continue watching,
Recently added, the larger genres); the films, the series and the collections each have a tab with a
grid of their own; search by title, actor or genre. Where there
is memory to spare the posters turn in space (cover-flow: the focused one comes forward, the ones
beside it turn in; the other rows dim) and the backdrop drifts. "Library Update" at the top looks through the folders. The 3D effects can be switched off in Settings › Library.
At the top the film left off last (or the newest) is offered with its own buttons. Filter narrows by
genre, picture, length and what is not watched yet, and sorts; "What to watch?" picks a few by the
time there is; films of one collection have a card together. The home screen has a card for the title begun last
(`continue_card`): OK plays it on, hold OK opens its page.
OK on a poster opens the title's page: play, continue, from the start, mark as watched, Soundtrack;
its drawn title from TMDB, the cast with faces, similar titles of the library; a series shows its
seasons and episodes. The library behind it is not seen and cannot take the cursor.

The player (Media3) runs in a process of its own (`:player`) and reads the NAS through SMB in 1 MB
blocks, the next block asked for while the current one plays, on one kept connection (a seek does
not log in again); the buffer is up to 200 MB, as the player's memory allows. While it loads, a
ring shows it with the read speed; the bar shows how much is ready ahead. Network errors are tried
again three times. A Dolby Vision decoder gets Dolby Vision only (the Sony's took plain films
too and showed nothing); a film that stops for good while loading starts again where it was
without the decoders it had (twice at most). The buffer is smaller on the TVs with less memory. AVI files with MPEG-4 video (XviD, DivX) are mended
on the way to the decoder (`AviMpeg4.kt`): Media3's AVI reader gives the TV's hardware decoder
neither the stream's headers (VOL) nor B-frame times in display order, and the Sony's MediaTek
decoder played nothing; the headers now go as the decoder's configuration, packed-bitstream
chunks are split and their placeholders dropped, B-frames get their display times. Where the screen has a mode with the film's frame rate (24 Hz for 23.976 fps,
50 Hz for 25), it switches to it. Dolby Vision (profiles 5 and 8; 7 plays as HDR10), HDR10, HLG, the TV's own decoders, sound
passed to the amplifier as it is. Subtitle files beside the film (.srt, .hu.srt, .ass, .vtt) are
offered with the film's own. ◀ ▶ skip (held: faster; the presses add up, the film jumps once
when they stop), OK pause, ▲ sound and subtitles, ⏮ the episode before, Back leaves; where it got to is kept, near the end counts as watched, the next episode follows.

The player's screen (`PlayerScreen`, the same over Media3 and VLC) is a title, a line and the time the
film ends; speed, buffer and formats are under Details. A pause turns into a page about the film
after a few seconds. At an episode's end (its credits chapter, or else the last part) a card offers the
next one: OK starts it, Back hides it. ▲ opens Sound, Subtitles, Picture and Chapters
(`FilmMenu`): sound delay, the subtitles' timing, size and place, and a search on OpenSubtitles
(needs an own free account and key, Settings › Library), whose file is kept.

- **Surround in stereo** (Settings › Library): the launcher mixes 5.1/7.1 to two channels itself
  (`core/Downmix.kt`), with clearer dialogue if wanted; "Left to the TV" is the way it was before.
- **Preview pictures** while seeking are made beforehand, while nothing plays, and kept in
  `\\NAS\share\.meta\previews`; one TV makes them for all (`FilmPreviews`). The films played last
  come first (a minute after the player closes), and every film first gets a quarter of its
  pictures, over its whole length, which the player already shows. Settings › Films tells how many
  films are done and what the work waits for, and can start it at once. A film the TV cannot read
  is tried three times, and again after an update of the launcher.
- **Where a film was left off** is shared between the TVs: each writes its own
  `\\NAS\share\.meta\watch-<id>.json`, and the latest entry counts (`WatchShare`, `core/WatchLog.kt`).
  The NAS user must be allowed to write.
- **Music and films** (`FilmMusic`): a chosen Magnus player pauses when a film starts here, and the
  library has a button to resume it. Soundtrack sends the film's title to a chosen Magnus app, which
  opens its own search with it (needs a Magnus server newer than 1.18.0).

This product uses the TMDB API but is not endorsed or certified by TMDB.

Without a TMDB key, or for what TMDB does not know, the library asks sources that need no key:
a series on TVmaze (story, genres, rating, cast, poster, wide picture, every episode's name, story
and picture), a film on Wikipedia (Hungarian first when the launcher speaks Hungarian, then
English; its opening and, where it has one, the poster). A page is taken only if its name is the
title and, for a film, it is about a film of that year. Their ids are kept negative: a TMDB key
added later looks them up again. Both CC BY-SA, named in the library and in Settings.

The TVs share what they found out through the NAS: a TV with a TMDB key writes, after each scan,
`\\NAS\share\.meta\library.json` (for each file, by its path in the share: which TMDB title,
film or series, season and episode; the titles' data; the episodes'), merged with what another TV
wrote there. Every TV reads it before looking anything up itself, so a TV without a key shows
TMDB's data too, and a file it took for a film but is an episode is put right. Writing needs the
NAS user's write access; reading works without it. Only TMDB's data goes there.

## Photos (Immich)

The photos on the home server's Immich, on the TV: Settings › Media › Photos connects it. The
address is the server's on the home network (for the Home Assistant add-on usually
`http://<server>:8181`); signing in with the Immich e-mail and password makes the TV a key of its
own that may only look (assets, albums, people, memories, partners, timeline: read only). The
password is not kept; the key is sealed with the other secrets, and shows in Immich under
Account settings › API keys. A key made there by hand works too (Advanced), or written into
`config.json` as `"photos": {"key": "…"}` over ADB, which the launcher moves into its sealed
storage at once.

- **Whose photos**: everyone's (the TV's account and the partners who share theirs with it, with
  "Show in timeline" on), only the account's own, or one partner's. A pill at the top of the
  photos screen switches it; captions say whose a photo is when there is more than one person.
- **The photos screen** (the photo button in the corners, `photos`): On this day (a row for each
  year), Albums, People (the account's own faces), then the months, newest first, more as the
  cursor goes down. OK opens a photo full screen (◀ ▶ through its month), Hold OK starts a
  slideshow from it, ▶❚❚ a slideshow of what the screen shows.
- **Search and filters** (Search and Filter in the header, the remote's search key): words search by
  what is in the photo (Immich's smart search, which needs its machine learning running); words
  that are just a place the library knows search by that place. Filters: photos or videos, a
  year, a place, a person, favourites; with no words, the filters alone (newest first). An album's
  or a person's screen searches within it. Searches answer with everyone's photos the account may
  see (its own and the partners' in the timeline); whose photos are shown still applies. Back
  clears the search.
- **Slideshow**: seconds per photo, a slow drift (Ken Burns) or a plain crossfade, shuffled,
  newest or oldest first, videos too or not, date and place on the photos.
- **Screensaver** (`PhotoDream`): all the photos, On this day, or an album; videos silent. Set as
  the TV's screensaver from the same page, over ADB
  (`settings put secure screensaver_components hu.otthon.launcher/.PhotoDream`), and back.
- **On this day** among the recommendations: found on a slow thread at most every six hours,
  shown the next time the home screen reads its rows; its own switch on the page.
- **Kids profile**: only the albums a grown-up ticks; none, no photos.

Keys in `config.json`, group `photos`: `url`, `whose`, `seconds`, `effect` (`kenburns`/`fade`),
`order` (`shuffle`/`newest`/`oldest`), `videos`, `caption`, `saver` (`all`, `today`,
`album:<id>`), `home_row`, `kids_albums`. The pictures stay in memory only: the photo server is
asked again after a restart.

## Music library

The music button opens the library of Music Assistant or Magnus in the film library's look: the chosen album's,
artist's or playlist's picture fills the screen behind its name, kind, year, genre and story; the
covers below in rows that turn in space (the same 3D effects switch, Settings › Library). The albums
have no such picture: seven covers to a line, with Magnus their genres and the order above them. The story
and the pictures come from TheAudioDB (its free shared key: biographies, artist photos and wide
pictures) and Wikipedia (English first, Hungarian only where there is no English; a page is taken only
if its title is the name and its text is about music). Kept on the NAS in `.meta\music`;
nothing found is asked again after a week. The launcher goes through the whole library in the background once a day (Settings › Library › Music stories shows how far it got; OK starts it now). An album or artist page shows the story beside the
songs or albums, over the picture.

Albums Music Assistant files under "Various Artists" whose songs are mostly (70%) by one artist
are shown as that artist's (worked out in the background and when the album is opened; kept in
`.meta\music\album_artists.json`). An album added to the library from a service whose songs
are no longer there (Qobuz) is looked up in the services Music Assistant has now (YouTube
Music…): its songs are listed and played from there.

The home screen's music card also shows music played on this TV itself (its own Music Assistant
player, found by the TV's address in the entity id or by its room), whichever player the card is
set to.

## DOS games

Settings › Library › Games folder says where the DOS games are: a network path with its own
sign-in (the film library's password is reused when it is the same NAS and user), or, by itself, a
share named Games on the library's NAS (`\\NAS\Games`) or a Games folder at the top of a share
the library reads (`\\NAS\share\Games`). It holds DOS games: one folder or one `.zip` per game (a js-dos `.jsdos` bundle works too). A picture beside it
with the same name, or `cover.jpg` inside the folder, is its cover; without one the launcher
looks for the game's box in RetroArch's collection (thumbnails.libretro.com, `GameCovers`; names are
compared without case, signs, articles and years), then for its English Wikipedia picture. What it
finds is kept on the NAS, and "no picture" only when both answered; Hold OK › Copy again looks anew. The home screen shows a Games button once the folder has something in
it (looked for every half hour until then, daily after).

OK starts a game (`DosActivity`): it is copied to the TV once as a zip (again when it changes on the
NAS) and runs in DOSBox compiled to WebAssembly (`assets/dos`, the js-dos `emulators` package,
GPL-2.0), on a page the launcher serves to its own web view; nothing comes from the internet. The
program to start is the only one, or the one named like the game; otherwise the TV asks once and
remembers. What the game writes (saves, settings) is kept on the TV (`files/games/<id>/changes.zip`),
on leaving and every five minutes; Hold OK › Forget the saves starts it fresh.

DOSBox runs on a thread of its own and draws straight onto the screen (an OffscreenCanvas; on the
page's thread where the web view cannot); in its menu, "Smoother when it lags" skips every 2nd or
3rd picture. WebAssembly has no dynamic recompiler, so the built-in DOS is about a fast 486: enough
for the 1990–94 games, not for GTA or Quake. Those (known heavy titles, or more than 60 MB) run in
RetroArch with its DOSBox Pure core when RetroArch is installed: it recompiles to ARM and emulates
3dfx Voodoo cards. The launcher copies the game to RetroArch's own media folder
(`Android/media/<retroarch>/RetroArch/games`; RetroArch Plus asks for no storage access) and starts
it with the core directly; the core is downloaded once in RetroArch (Online Updater › Core
Downloader › DOS (DOSBox-Pure)), which the launcher explains the first time. Hold OK › Run with
switches a game between the two. In RetroArch, holding Select (View) opens its menu.

Controls: the stick and the cross are the arrows; A Space, B Ctrl, X Alt, Y Enter, LB Y, RB N,
LT F1, RT F2, Start Enter, View Esc (held: the menu). Each game's buttons can be changed in its
menu (Back on the remote, the Xbox button, or holding View): continue, controller buttons, sound,
which program starts, save and quit. The remote's arrows and OK work too, and a keyboard is a
keyboard. When the game ends, the TV goes back to the list.

### Prehistorik 2 and the Blues Brothers games: their own engines

Prehistorik 2 (a game named so, or a file `PRE2`) runs with no DOS at all (`Pre2Activity`): in
Gregory Montoir's rewrite of the game's engine ("blues", github.com/cyxx/blues), in
twojstaryzdomu's maintained version (github.com/twojstaryzdomu/blues-sdl1), which fixed it for
screens wider than the original (the items and signs at a level's end, scrolling, gates), built
for the TV by `app/src/main/cpp` with libmodplug for the music. `patch_engine.cmake` changes a
copy of it further for the wide screen: more slots for monsters (24) and moving platforms (16),
which the engine fills with what is near the screen; a monster's "visible" test that compared
tiles with pixels (so far monsters took the slots of the ones in sight); the camera's right end
back to the level's width; and a hidden platform comes out whole when one of its blocks is hit,
as in the original (a flood fill, as missingno7/pre2_port recovered it from the DOS code), not
one block at a time. Both are fetched by CMake at build time, at
fixed commits, and are not kept in this repository; the first build needs the internet, and the
Android SDK fetches the NDK and CMake by itself. The game's own data files come from its zip as
for DOS (the folder with `MOTIF.SQZ` in it, the full DOS game or the demo), taken out on the TV
once (`files/games/<id>/pre2`).

The picture is 16:9 wide by default: the engine is asked for a 432×200 screen, so more of the
level shows at the sides (the menus and pictures stay 4:3 in the middle); Hold OK › Picture
switches to the original 320×200. It is scaled up on the GPU with "sharp bilinear" (each pixel a
sharp square, its edges blended over less than one screen pixel), at the DOS pixel's shape (1.2
times taller than wide). Hold OK › Unlimited lives is there for the kids. Both are also in the
game's menu (Back, the Xbox button or holding View), which starts the game again with them.

Controls: the stick or the cross moves, A, Y or up jumps, B or X swings the club, Start starts;
on the remote the arrows, up jumps, OK swings; the code screen takes the remote's number keys
(and a keyboard's a-f). Play/Pause pauses. The game runs in a process of
its own (`:pre2`): if it breaks, only the game closes; an error of the engine (a missing file) is
shown on its screen. Hold OK › Run with can still put it in the built-in DOS or RetroArch.

The same engine runs The Blues Brothers (a game or file named so: `libblues.so`, its data files
marked by `SPRITE.SQV`) and Blues Brothers: Jukebox Adventure (named "jukebox" or `BBJA`:
`libbbja.so`, `FOND.EAT`), one library for each game, with the same screen. The Blues Brothers
plays its music and sounds only with the Amiga version's files or the ExoticA set beside the DOS
files; without them it is silent. Jukebox Adventure's easy mode is no damage (it has no lives
cheat).

## Répakaland (easter egg)

Settings › System and about: press OK on the version number seven times. A small platform game of the
launcher's own: the bunny of the home screen's little visitors hops through three levels to its
burrow, throwing carrots (picked up on the way) at the foxes, the wolves and the bears. The bears
carry a rifle and climb up and down their ladders; a fox or a wolf goes with one carrot or a jump
on its head, a bear needs two. ◀ ▶ hop, OK or ▲ jump (held: higher), ▼ throws, Back pauses. The
bunny and the bears are drawn by the same code as the visitors; the fox and the wolf in the same
style. The best score is kept (`bunny_best`).

## Recommendations

Down on the bottom row of the home screen slides the page up: the bottom row stays at the top and
the streaming apps' rows fill the screen, "Continue watching" first, then the favorites' apps.
They are the preview channels and Watch Next programmes apps publish to the TV's listings provider,
the same ones the Google TV home shows; reading them needs `READ_TV_LISTINGS`, which the launcher
asks for the first time (Allow). OK opens a programme, Hold OK moves its row up or down (kept in
`reco_order`), Back or Up returns. A small mark at the bottom edge of the home screen shows there
is something below. Settings › Home screen › Recommendations switches them off, chooses the apps
and Continue watching, and resets the row order.

The pictures are shrunk to the size they are shown at and kept on the NAS (`.meta\reco`, anything
not fetched anew for a month going): after the first time they come from there, also after a restart. Once a day a kept picture is checked with its
server (`If-None-Match` / `If-Modified-Since`, nothing downloaded when unchanged), and at once
when its programme's title or description changed. The launcher listens to the listings provider:
the rows are read again only after an app published something (gathered for 30 s; while the TV
sleeps only noted). Behind a menu or the screensaver the new rows' pictures are fetched ahead,
never while something is being watched. The first row is built at once, the rest two per frame.
The size each app's pictures come in is in the log (`OtthonReco`) and in the TV's state
(`reco_images`).

## Recommendations and the dashboard

Down from the bottom row slides up the recommendations; OK on the status capsule in the top
right corner opens Home Assistant's dashboard.

## Wallpapers from the NAS

Settings › Home screen and look › Rarely needed › Wallpapers from a network folder: a Windows (SMB) share, e.g.
`\\192.168.2.2\NAS\Wallpapers` (computer, share, folder, user, password; the password stays
in the TV's config.json like the Home Assistant token). The picture set "Wallpapers (NAS)" then
shows whatever is in that folder (and two levels of subfolders): the launcher looks again every
half hour or on "Check the folder now", fetches only the picture on screen, keeps it on the TV,
and drops pictures that left the folder. A word in a picture's name or folder gives its part of
the day — hajnal / dawn / sunrise / reggel, nappal / day, alkony / dusk / sunset / este, éjszaka /
night — and others suit any time; karácsony / christmas / xmas / advent pictures are used in
Christmas mode instead of the Christmas illustrations. The pictures of a part of the day take
turns every hour; Settings › Home screen and look › Next wallpaper skips to the next one (any photo set).
Read with smbj (+ Bouncy Castle for NTLM's MD4).

## Design: Standard and Live

Settings › Home screen and look › Rarely needed › Tiles chooses between two looks of the home screen.
**Standard** keeps the apps' own banners as favourite tiles. **Live** makes the tiles taller
(about 4:3) and shows on each what the app recommends right now (from Android TV's
recommendation channels and Continue watching), with the app's banner as a small badge in the
bottom left corner. The tile under the cursor shows the title of the picture and moves on to
the app's next recommendation every 3.5 seconds with a soft cross-fade, like a Windows live
tile; the other tiles stand still, so only one thing moves at a time and the TV is not loaded.
An app that publishes nothing shows its banner large and darkened.

Both share one set of tokens in `Look`: small corner radii, the same everywhere — 6 dp (list
rows), 8 dp (tiles, covers, cards), 18 dp (every panel of glass, `Glass.RADIUS`) and 12 dp (the notes over
films and other apps, `Look.panel`); controls sit on frameless dark glass
(`Look.surface`). There is one cursor, white in the colour temperature of the time of day (`Tone`:
neutral by day, warmer at dawn, dusk and night): a control is filled with it (`Look.lit`, dark
text), a picture gets a white frame and glow and grows 1.06×. An app's card glows in the app's own
colour, a recommendation in the colour of its picture, without the frame. On the home screen the
Now playing and Continue cards are only a picture until the cursor is on them (`OpeningCard`); then they open, stay glass, and only their round button lights up. With Magnus there is a third one: what the listener heard on the phone (`PhoneCard`); OK moves it to the TV's player from the same second. The music screen's Favourites tab has the profile's favourite albums and songs, lists, stations and history.
Colours follow the theme the profile has in the Magnus apps (`Skin`, the table in `core/BrioLook`): panels,
buttons, switches, sliders and marks. The cursor's white, the app cards and the green of "all is well" do not
change. Quick settings, every menu, chooser and form (`Popup`, `Glass.under`), the signal path, the AI DJ and the players open on glass (`Glass`): on a TV of the high
tier what is really behind it, blurred; on the medium tier only the background picture; on the low tier, and over
films and other apps, a solid panel. The home screen's cards, round buttons and status capsule are cut from one
blurred copy of the background (`Pane`), made again only when the picture changes; on the low tier they are plain dark glass. So are an open folder and the profile picker. The
settings stand on two large panels of the same glass (`Sheets`), darker, for their long lists. They are clearer than a panel and have no edge.
Every page opened from the home screen has the same header (`PageHead`): its name and tabs on the
left; search, filter, three dots (what is seldom needed) and the clock on the right, always in this
order (the library and the music screen have no clock). The launcher's own
pages have no text under 12 sp (24 pixels of 1080).
Everything sits at the same distance from the edges of the screen on the home screen and on every
page (`Edge`), and every function button is the same round one, opening into an oval with its name
(`OpenButton`); pills, tabs and chips are fully round (`Look.pillRadius`).

## Home screen corners, favorites row, clock

Settings › Home screen decides which of the launcher's own buttons sit in the two corners, and in
what order: up to five in the bottom left, up to four in the top right. The buttons: All apps,
Library, Games, Cameras, Music, Home Assistant dashboard, Today and Quick settings. Each can go in
either corner, or be left off; the status bar (the Home Assistant statuses in one capsule) is one
of the four at the top and only fits there. Quick settings can be moved but not removed, as the
settings open from it. A button whose part isn't set up (no library source, no games, no cameras,
no Home Assistant) stays hidden until it is. With the status bar empty, the dashboard button
takes its place. In `config.json`: `home_bottom` and `home_top` (lists of `apps`, `library`,
`games`, `cameras`, `music`, `dashboard`, `today`, `quick`, `status`); without them the corners
are as before.

The corner buttons and the quick actions are round icons that open into ovals with the name beside
the icon under the cursor, (`button_expand`, the default).
Settings › Home screen › Buttons in the corners › Button names can choose plain icons or the short
name under each button (`button_labels`) instead. Settings › Home screen › Favorites row shows or hides the row of
apps (`favorites_row`, the favorites are kept) and can put the apps' names under the tiles
(`app_names`).

Settings › Home screen › Clock and weather: digital or analog (`clock`), 24 or 12 hours
(`clock_format`: `24`/`12`), the date below it (`clock_date`), on the left or in the middle of the
top (`clock_position`: `left`/`center`), and the weather off, in the status bar or large beside the
clock (`weather_chip`, `weather_place`: `bar`/`clock`).

The status bar is short (numbers without their name, words with it), full (always name and value) or
compact (icon and value; `status_style`: `short`/`full`/`compact`). The top right corner never runs into the clock: when the full statuses do not
fit beside it, the bar turns compact by itself, and if that is still too wide the last statuses
step aside until the screen is built again. In the settings' lists (statuses, quick actions,
cameras, to-do lists, dashboard items) each entity shows its current value, read from Home
Assistant; its id is in the description at the bottom of the panel.

Coming back from an app, the cursor goes back where it was (a favourite, a corner button, a quick
action); Home pressed on the home screen itself still goes to the first favourite. The
"Recommendations" mark at the bottom edge can be switched off (`reco_marker`).

## Storage and the file manager

Settings › Storage is the one place for every folder the launcher reads: the film library's
folders (on the NAS and the USB drives), the wallpapers' folder and the games' folder, grouped by
NAS. OK on a folder: look inside, check it, change its path or its user and password, rename,
remove. A new password can be given to every folder on the same NAS with the same user in one go.
Each folder is still kept where its part keeps it (the library's list, `nas` in `config.json`,
the games' setting); the pages that use them link here.

The file manager (Settings › Storage › Open the file manager, or Look inside on a folder) only
looks: folders open, the library's films play, pictures show full screen (◀ ▶ step through the
folder's pictures). Back goes up a folder, then to the list of places.

## Extra time for the kids

On the kids' sleep screen (time used up, bedtime, before wake-up, paused), More time (grown-up)
asks for the PIN, then +15 min, +30 min or +1 h. The extra time is on this TV only, from now (or
from the end of extra time already given); the time pill shows until when. It is kept in a file
of its own so the button service's process lets the apps open at once.

## New in the library, controllers

The recommendations have a "New in the library" row (after Continue watching, movable like the
others): the films and series added in the last two months; OK opens the title's page in the
library. Settings › Home screen › Recommendations › New in the library (`reco_library`).

Games › Controllers (also Settings › Media › Controllers): the connected controllers with their
battery where the TV can tell (from the controller on Android 12 and later, from Bluetooth
before), pairing a new one (the TV's accessory screen), and a test that shows every button and
both sticks live. The remote's Back leaves; the controller's own buttons only show in the test.

## The PIN

The PIN question comes up at once, checked against the PIN kept on this TV; Home Assistant's
newest PIN is asked for meanwhile and counts as soon as it is in (a PIN changed there a moment
ago is asked for once more before a try counts as wrong). After three wrong tries in a row the
next try waits 30 s, doubling each time up to 10 min; a right PIN clears it.

## Start-up test

Every build first starts the home screen (fresh, with every option on, with the kids profile)
and every settings page on Robolectric, on Android 9 and 14, measured, laid out and drawn at
1920×1080 (`StartTest`). A crash on the way fails the build, so it is never released. Branches
named `debug/…` run only this test, without signing or releasing anything.

## Look

The home screen's controls share one look, in the manner of Google TV: round icon buttons (Today,
TV settings, Launcher settings, All apps, Dashboard, Cameras), the statuses together in one glass
capsule with thin lines between them, and pills for the scenes and the inputs. All of them sit on
the same dark frosted glass. The cursor is the same everywhere on the home screen: the soft glow
of the app row, gliding from one control to the next; the focused control turns solid dark inside
its glow, with a thin light edge, and grows a little, and in a row (the round buttons, the scenes) its neighbours step
aside with a small spring, like the app tiles. The status capsule only grows; the cards stay glass and light up their button. No name labels pop up under the buttons.
Lists elsewhere (settings, quick settings) keep the light fill. A frame with the glow around it is only for what must stay visible under the cursor: pictures and the lamps' sliders. A glow is only cut where a list
really scrolls, and only in the direction it scrolls.

## Little visitors

Settings › Home screen and look › Rarely needed › Bears and bunnies (Off / A few / Lots) lets a few drawn bears and bunnies
live on the home screen. They walk along the tops of the tiles, chips and buttons and rest now
and then. Bunnies hop from tile to tile, stop for a carrot, and jump up when the tile under them
gets focus. Bears waddle, wave, step across small gaps and, to reach another row, set up a
ladder, climb it and pack it away. They are drawn about thirty times a second and stop whenever
the home screen is covered.

Settings › Home screen and look › Rarely needed › Christmas swaps them for reindeer with red collars and little bells
(at least a few, even with Bears and bunnies off). They trot along the tiles, leap across gaps
and nibble at the frost now and then. Every minute or two Santa's sleigh, loaded with presents
and pulled by two pairs of reindeer, flies across the screen and leaves a trail of gold dust;
halfway across Santa waves. The app tiles light up with a twinkling string of fairy lights
instead of the coloured glow.

Every minute or two one reindeer leaps off the edge of the screen and comes back with a little
decorated tree or a wrapped present on its back, finds a spot and sets it down on top of a tile.
At most four stay; when another one arrives the oldest fades away. Once in a few minutes one
finds a magic cookie, eats it and floats around in the air for a while, trailing glitter, then
glides back down.

The background becomes a Christmas landscape with gently falling snow, whatever background is
chosen: a snowy village with a lit tree on the square, a log cabin in the forest with a snowman,
and a frozen lake under the northern lights. They take turns, a new one every hour, and follow the
time of day like the other landscapes (pink dawn, blue day, violet dusk, moonlit night with warm
windows). They are drawn from data in `assets/winter/`, made by `tools/winter/gen.py`;
`python3 tools/winter/gen.py --preview out/` draws every scene at every time of day as PNGs.

## Music: Magnus and Music Assistant

The note button in the bottom row (next to Cameras) opens the music library as pages, the way the
streaming apps work. Back goes back a page. It steers one of two systems (package `music`, both
behind the interface `MusicSource`; the screen knows no other difference):

- **Music Assistant**, through Home Assistant (`MaSource`).
- **Magnus**, the house's own music server, asked directly (`MagnusSource`, `MagnusServer`); works
  without Home Assistant too. It is connected in Settings › Music › Magnus: the server is found on
  the network (UDP port 5580) or by its address, and lets this TV in with the six-digit code its web page
  shows under Add a device. The TV's key is kept with the other secrets, not in the settings. A
  server with a new address is found again by itself. With several profiles on the server the page
  also says whose favourites and history this TV uses.

With both set up, Settings › Music › Music system chooses, and so does the last line of the list
of players. The one connected last is used until then.

- **Library**, the full width: tabs (Home, Playlists, Albums, Artists, Radio) and search. Home
  has rows of covers (recently played albums, playlists, radio, the artists played most,
  recently added albums); the tabs are grids. Covers Music Assistant has no picture for get a
  gradient with the name on it.
- **The corner** of every page, one press up: a Now playing chip (small cover, the song, bouncing
  bars) that opens Now playing, and the player pill that picks where the music plays. It starts
  with the player last chosen on this TV, or a Music Assistant player in the TV's room. Switching
  player while music plays offers to move the music along (transfer queue).
- **An album or a playlist** opens on its own page: the cover, Play / Shuffle / Radio, and the
  songs (from Home Assistant's media browser). OK on a song plays the album from that song; hold
  OK for only this song, play next, add to the queue, radio, or another player. The song that is
  playing is marked.
- **An artist** opens on a page with Play / Shuffle / Radio and the artist's albums.
- **Discover** (`DiscoverPage`, with Magnus only: Music Assistant does not tell every album's genre
  and year) shows the whole library in one picture, in three ways; one press up from the picture leads to the
  buttons that change the view, and the last one is kept:
  - *Music river* (`RiverView`): genres are currents along the years, the albums float in them. Left
    and right go through time (held: from year to year), up and down from genre to genre, OK opens.
  - *Star map* (`SkyView`): genres are constellations, albums stars. OK flies in, from the whole sky
    to a genre's albums and to one album, whose songs circle it; OK there plays. Back flies out.
  - *Jukebox* (`RecordView`): one great record with the covers around its rim, by artist. Left and
    right turn it (held: from letter to letter), OK plays, down goes to the songs on the record's bands.
    A button narrows it to one genre.
  Where everything stands is worked out in `core/Discover.kt`, so it can be tested without a screen.
  It reads the server's `sky` command, and works with servers before 1.15 too. With the low
  performance tier or without animations the pictures stand still between two presses.
- **Radio** (`RadioPage`, with Magnus; Music Assistant keeps its covers) is a receiver of the late
  seventies: brushed aluminium with a warmly lit scale (`RadioView`). What is on the air in the chosen town stands at its frequency; the stations of a country
  or of the whole world stand at their place on the earth, from west to east. Left and right turn to the
  next station, OK plays it on the chosen player (OK again stops it), hold OK for the favourites, more
  about the station, or another player. Down leads to the favourites as keys. The buttons above choose the
  band, the town or the genre, search by name, and show the same stations as a list (`StationList`).
  The scale is worked out in `core/Radio.kt`. The frequencies need a server from 1.18 on; with an older
  one the scale begins with the country's stations. Stations and logos are kept in memory only.
- **Now playing** (`NowPage`) is made to be read from the sofa: the artist's wide photo over the whole screen
  (or the cover, blurred), the cover large at the bottom left, the song in large letters, the
  file's quality (e.g. FLAC · 96 kHz · 24 bit) and with Magnus also what happens to it on the way
  (Bit-perfect, To DSD256), and the progress, drawn on the track's own peaks when Magnus knows them. The
  controls (previous / play / next, volume where the player has one, the player, Magnus's queue, the
  album) go away after eight seconds without a button and what comes next takes their place; any
  arrow brings them back, OK plays or pauses at once. Everything moves a few steps aside each
  minute against burn-in, and the TV stays awake while music plays.
  With Magnus a button beside the clock makes another page of it: the cover in the middle, a large VU
  meter for each channel on its left and right (`MeterView`, the same instruments as in the Magnus
  apps), the song below; the TV remembers it. The server measured the levels beforehand (op `levels`,
  server 1.32 on), the TV asks once for each song and moves the needles by its own clock
  (`core/Levels.kt`); a song not measured yet goes by its peaks, both needles alike, and at a radio
  station they rest. Everything but the needles is painted once. The medium tier moves them 30 times a
  second, the low one 20 times and without their shadow.
- Radio stations and songs in search results play at once; hold OK on any cover for play next,
  add to the queue, radio mode, or another player.

When nothing is chosen as the now-playing card in the settings, the home screen's card follows
the Music Assistant player last used here; hold OK on it to open Now playing. The remote's media
buttons control the player. The button hides itself when there is neither Magnus nor Music Assistant.
With Magnus chosen, the card shows what its player on this TV's music screen plays (OK plays or
pauses it, holding OK opens its Now playing), unless something in Home Assistant plays and Magnus does not.
(With a Roon card chosen, holding OK on the card still opens the Roon zones.)

## Kids profile

Settings › Kids profile turns on a second profile for the kids: their name, a four-digit PIN,
and the apps they may use (YouTube Kids, Disney+ and Netflix to start with, if installed). Their
home screen has a big clock and a hello, the allowed apps on big tiles with candy-coloured frames
that bounce when the cursor arrives, and below them what those apps recommend; the reindeer or
bears walk on the big tiles too. There are no Home Assistant panels, cameras, settings or other
apps. The round avatar at the top right switches profiles: from the grown-ups' screen straight
into the kids profile, back only with the PIN (entered with the arrows, or the number buttons).
"When the TV wakes up" decides what greets whoever turns the TV on: "Who's watching?" (the
profiles as big round pictures; the grown-ups' one asks for the PIN), straight into the kids
profile, or the last profile. The PIN can also be kept in Home Assistant (`input_text.kids_tv_pin`,
a password field): every TV then uses it, and a PIN set on a TV is saved there. While
"Who's watching?" is up, or the PIN is asked for, the cursor stays on the profiles: nothing on the
screen beneath can be reached or opened.

Each profile has a picture (Settings › Kids profile › Kids' picture / Grown-ups' picture): the
name's first letter, one of 24 built-in pictures (animals, a rocket, a rainbow…, each on its own
candy colour), or the photo of a Home Assistant person (Settings › People in Home Assistant),
fetched once and kept on the TV. In `config.json`: `kids.avatar` and `kids.main_avatar`
(`""`, `"emoji:🦊"` or `"photo:person.anna"`).

The app lock (the same accessibility service as the colour buttons, switched on over ADB) sees
every app that comes to the front. In the kids profile anything else than the allowed apps,
opened by voice search, from another app or cast from a phone, and also the TV settings, the
Play Store and the stock home screens, sends the TV straight back to the kids screen with a
friendly note. System overlays (volume, keyboard, screensaver) are left alone.

Time: with Home Assistant's "Kids TV" helpers (`input_number.kids_tv_daily_limit`,
`input_number.kids_tv_minutes_today`, `input_number.kids_tv_extra_minutes`,
`input_datetime.kids_tv_bedtime`, `input_datetime.kids_tv_wake_up`, `input_boolean.kids_tv_allowed`)
the daily time, bedtime and wake-up are shared by every TV and set from the phone; every minute
spent in an allowed app is added to `kids_tv_minutes_today`. Without them the settings page has
its own daily time, bedtime and wake-up for this TV. When the time is over, before wake-up, after
bedtime or while "allowed" is off, the kids screen shows a sleepy moon with floating Zzz instead
of the apps, and ten minutes later (bedtime, time over) the TV goes to sleep.

## Colour buttons

Settings › Remote gives each of the remote's red, green, yellow and blue buttons a Home Assistant
action: a scene or script to run, a light, switch or helper to toggle, a button to press, or a
camera to pop up (with its name as the caption). A short message confirms the action.

By default the buttons work on the home screen. "Colour buttons work › In every app" switches on
`KeyService`, an accessibility service that sees the buttons before any app does; the launcher
asks Home Assistant's Android TV integration to enable it over ADB (other accessibility services
are kept). Only buttons that have an action are taken over, the rest still reach the app
(teletext, programme guide). Choosing "On the home screen" removes the service again.

## Amplifier volume

For an amplifier that only listens to infrared (the Musical Fidelity M6si500), the TV remote's
volume and mute buttons can work the amplifier instead of the TV, in every app, through an
infrared remote in Home Assistant (a Broadlink). Settings › Remote › Volume buttons: choose the
Broadlink's `remote.` entity, then teach it the amplifier remote's Volume +, Volume − and Mute
(Teach the Broadlink…, each row waits 15 s for the button). The commands are saved in the
Broadlink under the device `amplifier` as `volume_up`, `volume_down` and `mute`; commands
learnt earlier under other names can be used by editing `amp_volume` in config.json:

```json
"amp_volume": { "remote": "remote.broadlink", "device": "amplifier",
                "up": "volume_up", "down": "volume_down", "mute": "mute" }
```

Holding a button keeps stepping (about 7 steps a second); steps pressed while earlier ones are
still on their way are sent together with `num_repeats`. A small sign in the top right corner
shows the direction. Set the TV's optical output to a fixed level.

## Gear button and quick settings

Remotes without a gear button (the Sony's): Settings › Remote › a colour button › "Open the quick
settings" puts the panel on that button, in every app.

Google TV home answers the remote's gear button with its settings panel. With Google TV home
switched off, the launcher's `KeyService` takes the button and opens its own **quick settings**,
over whatever is on screen (a film keeps playing): a solid panel at the right with the time, the
power button and, with the kids profile on, the kids' picture as a bubble to switch to it.

- **Round buttons**, each opening into its name and what it is set to now: Inputs (listed in the
  panel), Sleep timer (off → 15 → 30 → 60 → 90 → 120 minutes, amber while it runs; the TV goes to
  sleep through Home Assistant's ADB), Network (the Wi-Fi's name, or Ethernet; the name needs
  location access, also in the background, since the panel opens from the button service: given
  over ADB), Running apps (the biggest first with their memory; OK brings one to the front, the
  round ✕ beside it or holding OK closes it, Close all closes them all; over ADB) and Settings
  (the launcher's, all of the TV's).
- **Lamps** of the TV's room as sliders: all of them, then the ones chosen in Settings › Smart home
  › Quick settings lights (without a choice, the room's light groups). ◀ ▶ set the brightness, OK
  switches. "All lights" dims only the lit ones, each from where it is. The brightness goes out
  when the presses stop for a quarter of a second (`home/LampSlider.kt`, `core/RoomLights.kt`).
- **Camera**: a still picture of the first camera, OK opens the camera wall; beside it the switch
  of the camera pop-ups.
- **Notifications and camera alerts** of the last 24 hours, only when there are any: the newest
  four, All notifications for the rest. OK on an alert opens that camera with the recording of its
  detection, ▶ dismisses an entry, Clear all clears them. They are kept in `files/inbox.json` on
  each TV; what came while the TV slept is taken from Home Assistant's history (the sensors' and
  the notification helper's), so it is there too.

The power button offers Turn off (a complete shutdown, not sleep, so the optical output goes quiet
and a DAC that picks its input by itself lets go of the TV) and Restart. The remote's power button
starts the TV again. There is no Picture or Sound: the TCL's own menus only open over a film, and from the
home screen only Android's generic page would come. The TCL does not let an app start the
screen saver either. The gear again or Back
closes it; it also closes after half a minute. The gear in the home screen's top right corner opens it too. The home screen has no TV-settings or profile
button any more: both are here. Settings › Remote ›
Gear button opens: Automatic (the panel while Google TV home is off), Quick settings (always),
Display & sound, All settings, or TV decides.

## Resolution

The menus of these TVs are drawn at 1920×1080 and stretched to the 4K panel; only films and
pictures in a player are 4K. The TCL's graphics plane is limited to 1920×1080
(`ro.surface_flinger.max_graphics_width`), so `wm size 3840x2160` would only enlarge everything,
not sharpen it: the launcher has no 4K switch. `restore-tv.bat` sets the TV's own 1080p and
density again if they were ever changed.

## The TV's own ADB

What only ADB may do (closing apps, turning the TV off, the sleep timer, giving the launcher its
permissions, installing updates) the launcher does itself on the TV's network ADB, connecting
from inside the TV to 127.0.0.1:5555 with a key of its own. The first time (once, on the home
screen, or from Settings › System › This TV's own ADB) the TV asks "Allow USB debugging?":
tick Always allow, then Allow. Until then, and whenever it fails, Home Assistant's Android TV
(ADB) integration does it as before. Commands that outlive the launcher (its own update, a
restart) are started apart from the connection, so they finish when the launcher is replaced.

## Camera detections

On the camera page, in a camera's full-screen view, **▼** opens a strip of that camera's
detections from Frigate (newest first, older ones load as you go right): the picture, what was
seen and where, when, and how long. **OK** plays the recording full screen with its sound;
**◀ ▶** step to the newer / older detection, **OK** pauses, **▲ ▼** jump 10 seconds, **Back**
returns to the strip, and **▲** or **Back** there returns to the live picture.

The list comes from the Frigate integration of Home Assistant (`frigate/events/get` over the
WebSocket API); the camera's `camera_name` / `client_id` attributes tell which Frigate camera it
is. Recordings play from the integration's clip link, or failing that as a stream of the same
minutes from the recordings.

## Camera pop-ups

When one of the chosen sensors turns on (by default: Frigate seeing a person on any camera of the
camera wall except indoor ones), that camera appears in the bottom right corner for a while, over
whatever is playing (on a TV with little memory, such as the 2 GB Sony, not over the open quick
settings: there the alert just goes into their list, since it ran out of graphics memory with both
at once; a TV with more memory, such as the TCL, shows it over the panel too). While it is up, Back closes it, OK opens the camera full screen and any other
key just closes it (volume keys still work). A background service hears every change of the
sensors at once over Home Assistant's WebSocket (subscribe_entities), also while the TV is off,
for the quick settings' list, which collects the alerts even with the pop-ups off; while that line
is down it asks every two seconds (15 while the TV is off) and reconnects by itself. Settings › Cameras › Pop-ups (or the Camera
alerts switch of the quick settings) switches it off, sets how long it stays,
and edits the sensors. Drawing over other apps is allowed over ADB:
`appops set hu.otthon.launcher SYSTEM_ALERT_WINDOW allow`. The launcher asks Home Assistant's ADB
for it by itself (at most once an hour) whenever it is missing, and `update.bat` gives it on every
install from the PC, so a fresh install on a new TV does not stay without pop-ups.

Settings › Cameras › Live video plays the full-screen view and the pop-ups as video from
Frigate's RTSP restream (`rtsp://{host}:8554/{camera}` by default, editable), with Android's own
player; the Frigate add-on has to publish its port 8554. A stream that does not start within ten
seconds falls back to the still pictures.

## Carrying a TV's settings across a reinstall

When Android will not take a new launcher as an update (its signing key changed), the settings
are carried over by hand: `am broadcast -n hu.otthon.launcher/.CarryReceiver -a
hu.otthon.launcher.EXPORT` (ADB only) writes `carry.json` into the launcher's folder: the
settings with their token and password, and the app's own stored values (the kids' profile, the
music player…; not this install's ADB key). Copy it away, uninstall, install the new launcher,
put the file back: the launcher takes it in the first time it reads its settings and deletes it.

## Memory

Each TV gets a memory tier, from the RAM Android reports (less than the label says: the picture
and video hardware keep their share): from about 2.2 GB **high** (the TCL), from about 1.5 GB
**medium** (the 2 GB Sony), below that, or on a TV Android itself calls low-RAM, **low**. Near a
boundary the per-app limit the maker set decides. Medium has the tighter budget (smaller picture
caches, the settings building their pages a moment after the cursor stops, no camera pop-up over
the open quick settings); low has plainer graphics as well. After a crash for want of memory (a
Java OutOfMemoryError, or the graphics driver reporting GL_OUT_OF_MEMORY / EGL_BAD_ALLOC in the
log) the launcher steps one tier down by itself, at most twice, and keeps it. Settings ›
Background › Performance overrides it (the launcher restarts); `"performance"` in the settings
file does the same. The tier and why are in the Home Assistant sensor (`tier`, `tier_reason`).

On the high and medium tiers the picture caches stay, also while the TV sleeps or another app
is in front (loading again is what makes a screen slow); they go only when Android is about to
stop the launcher or memory is critically short, since a stopped launcher loads everything from
nothing. A low-tier TV lets its pictures go at once when it sleeps or goes behind another app,
and gives back more, graded, on Android's memory warnings. The banner and icon cache keeps at
most 60 apps.

## The TV's state in Home Assistant

The launcher tells Home Assistant what the TV is doing, as a sensor of its own,
`sensor.<the TV's name>_launcher` (the name from Android's device name, e.g.
`sensor.living_room_tv_launcher`; `"state_entity"` in the settings file sets another):
`off`, `screensaver`, `home` (a launcher screen in front), `menu` (the TV's settings, the app
store, the search) or `watching` (any other app). The button service sees every app that comes to
the front; the main process sends the state on each change and every five minutes (Home
Assistant forgets such a state when it restarts). Attributes: `app`, `app_name`, `version`,
`model`, `android`, `low_memory`, `crashes_24h`, `last_crash`, `notifications`, `updated`.
`"report_state": false` switches it off.

## Notifications

Home Assistant can show a short message on the TV, as a card in the top right corner over
whatever is on. The card takes no keys, so the remote keeps working in the app, and it goes away
by itself after a few seconds (Settings › Home Assistant › Notifications: on/off, how long, a test
card). It uses the same background service and the same "draw over other apps" permission as the
camera pop-ups, and only runs while the TV is on.

Home Assistant writes the message into a text helper, `input_text.tv_notification` by default
(Settings › Home Assistant › Notifications › Text helper), as

    <sent, unix seconds>|<icon>|<level>|<title>|<text>

for example `1794651277|garage|warn|Garage gate open|Open for 15 minutes`. The icon is a
drawable name without `ic_` (`garage`, `storm`, `washer`, `bin`, `bell`, `door`, `car` ...;
unknown names show a house), the level `info`, `warn` or `alert` colours it. A message older than
two minutes is not shown. A text helper holds at most 255 characters, so keep it short.

## Today

The calendar button next to the settings opens a panel with what needs a look at home (open doors
and gates, unlocked cars, low fuel or batteries among the dashboard items), the next twelve hours
of weather, the calendars of the coming week, the to-do lists (OK marks an item done) and who is
at home; sunrise, sunset and whether it is a workday sit under the clock.

## Updates on the TV

Settings › About › Check for updates looks at the latest GitHub release; OK downloads it and has
Home Assistant install it over ADB (copied to `/data/local/tmp` first: the package manager may not
read the app's own folder).

Home Assistant (or a PC) can start an update on a TV over ADB, without touching the TV:

    adb shell am broadcast -n hu.otthon.launcher/.UpdateReceiver -a hu.otthon.launcher.UPDATE

The launcher checks GitHub, downloads a newer build and has Home Assistant install it. Only the
TV's shell can send this (the receiver requires the `DUMP` permission). `--ez force true`
installs the latest release even when it is not newer. The Home Assistant script
"Update TV launchers" sends it to every TV. The home screen checks every six hours and puts a dot on the
settings button when there is something newer.

After an update the launcher has the system compile it ahead of time
(`cmd package compile -m speed -f`, over its own ADB or Home Assistant's; a baseline profile in
the APK does the same on its own over time), and starts again with the compiled code the next
time the TV goes to sleep.

## "Nobody in the room" warning

Before Home Assistant switches a TV off because the room looks empty, it writes
`id|target|auto_off|seconds` to the helper `input_text.tv_command` (`target`: the TV's state
sensor, e.g. `sensor.living_room_tv_launcher`; `id`: the time in seconds). The launcher shows a
countdown at the top of the screen; any button on the remote keeps the TV on: the key is used up
and Home Assistant gets the event `otthon_tv_keep_on` (`{"entity": target}`).
`id|target|cancel` takes the warning away (someone walked in). The Home Assistant script
"Living room TV auto off with warning" does this and switches the TV off when nobody answers.

## Making it the default home app

Settings › Home screen › Home button opens. Android TV only allows this over ADB, so the launcher
asks Home Assistant's Android TV (ADB) integration to run the commands on the TV:

    pm disable-user --user 0 com.google.android.tvlauncher     # hand Home to this launcher
    cmd package set-home-activity hu.otthon.launcher/.HomeActivity

    pm enable com.google.android.tvlauncher                    # give it back to Google TV home

From a Windows PC, `home-button.bat` in the project folder does the same over ADB on its own
(no Home Assistant needed): run it to see the current choice and pick one, or pass `launcher` or
`google` (and optionally the TV's address).

Google's home app has a higher priority than any installed launcher, so the TV always picks it
while it is switched on; that is why it is switched off rather than just outranked. It stays
installed. The TV's player in Home Assistant is found by the TV's address, or set it as
`"adb_entity"` in the settings.

## Building on a Windows PC

Needs JDK 17. One-time setup, in PowerShell (installs Git if missing, the Android SDK
command-line tools, adb, platform 34 and build-tools 34, and clones this project to
`%USERPROFILE%\bhevesiatvlauncher`):

    irm https://raw.githubusercontent.com/bhevesi2/bhevesiatvlauncher/main/tools/setup-windows.ps1 | iex

After that, `update.bat` in the project folder pulls the newest source, builds the APK and
installs it on the TV over ADB (`update.bat <address>` for another TV, `update.bat build` to only
build). The first time, the TV asks whether to allow debugging from the PC.

Every release is signed with the release key, which is kept out of the repository: GitHub
Actions takes it from the repository's secrets `SIGNING_KEYSTORE_B64` (the PKCS12 key store,
base64) and `SIGNING_PASSWORD`; a build without them publishes nothing. A build on a PC signs
with the same key only when `SIGNING_STORE_FILE` and `SIGNING_PASSWORD` point to it. Every build
gets a time-based version code. (Until November 2026 the key was in the repository; it was
replaced, which meant reinstalling each TV once: see "Carrying a TV's settings".)
