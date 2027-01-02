# Fidelio 0.1.0 (Minecraft 1.21.5, Fabric, Java 21)

Done: project setup and recording storage.
Not done yet: capturing gameplay, playback, video export, UI.

Build: push these files to a GitHub repository, open Actions, run "Build Fidelio"
and download the fidelio-jar artifact.

## 0.2.0
Records automatically when you join a multiplayer server. F8 stops and saves; leaving also saves.
Singleplayer, pause, playback, export and UI are not done yet.

## 0.3.0
Title screen button opens the recordings manager: search, sort, rename, export a copy
of the recording file, delete. Playback and MP4 video export are not done yet.

## 0.4.0
Options button on the recordings screen. Settings are saved in config/fidelio.properties.

## 0.5.0
Pause menu controls: Record, Save, Pause/Resume, Discard.
In multiplayer, data is captured to a temporary file from the moment you join, so a recording
started later still has the world. Saved files include that earlier data and paused data;
future playback will skip over it. The temporary file is removed when you leave.

## 0.6.0
Editing logic (clips, undo, camera keyframes, project files) in dev.fidelio.editor.
Nothing in-game uses it yet: playback has to be built first.

## 0.7.0
Playback: choose a recording on the title screen and press Play. Play/pause, 10 second skips,
seek bar, 0.25x to 4x speed, Hide and Stop. Seeking backwards reloads from the start.
The recorded player is not drawn, and own arm swings and sounds are not captured yet.

## 0.7.1
Playback applies packets one by one. A failing non-essential packet is skipped and counted;
an essential failure names the packet on screen and in latest.log.

## 0.8.0
New recordings also capture your game mode, hotbar, items, arm swings, item use, HUD and
camera view, open inventories and the cursor. Older recordings play as before.

## 0.9.0
New recordings keep the state behind Minecraft's own animations (swing, item use, attack
cooldown, pose, sneak, sprint, swim, body and head turn, block breaking). Replay speed now
changes the game's tick rate, so animations follow it; pause freezes them.

## 0.10.0
Seeking hides the world and shows progress, without replaying old sounds and effects.
One recorded position per tick, view bobbing, and vanilla inventory and chest textures.

## 0.11.0
If Record is pressed after joining, the saved file now starts at that moment. Earlier data
is reduced to what rebuilds the world. Applies to Minecraft 1.21.5 recordings saved from now on.

## 0.12.0
Player bar moved to the top, hides itself while playing and returns on a tap. Camera button
(Auto, 1st, 3rd, Front). Seek progress now moves.

## 0.13.0
Seeking and starting skip chunks, entities and effects that are gone again before the chosen
time, and spend more of each tick loading.

## 0.14.0
Options > About > Export test encodes a short MP4 to check that export works on the device.
It uses JCodec (FreeBSD licence, https://github.com/jcodec/jcodec). Replays cannot be exported yet.
