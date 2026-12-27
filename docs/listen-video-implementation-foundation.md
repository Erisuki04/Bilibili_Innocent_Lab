# Listen-video feature: implementation foundation

Status: investigation complete; implementation is intentionally gated on host-player API verification.

Target experience
- Leaving a video detail page should preserve the active media session and expose a compact resume surface.
- “Continue watching” returns to the same video and restores the last known playback position.
- “Listen to video” keeps audio playing while video presentation is hidden, with normal pause/resume/seek controls and Android media-session integration.
- Speech captions are generated from the audio track (ASR), aligned to playback time, and shown as synchronized rolling text. This is not limited to subtitles already embedded in the video.

Verified existing project capabilities
- `PlayerAiSubtitleFeatureInstaller` only opens Bilibili's AI-subtitle eligibility/request gates. Its own source comment states that subtitle tracks and generation remain owned by Bilibili's server. It does not perform speech recognition locally.
- `SystemMediaNotificationFeatureInstaller` enables Bilibili's existing system-media-controls device-decision flag. It does not create a detached player or a mini-player UI.
- `PlayerSubtitleStyleFeatureInstaller` modifies the host subtitle style package. It is not an ASR engine or a transcript timeline.
- `plugins/audio-ort` packages GTCRN through ONNX Runtime. GTCRN is a speech-enhancement/noise-reduction model, not an automatic speech-recognition model. Reusing it as ASR would be incorrect.

Implementation sequence

## Phase 1: host playback handoff (required before UI)
1. Inspect the exact Bilibili 9.25.0 player/service classes at runtime or from matching symbols.
2. Identify the authoritative media identity (avid/bvid, cid), current position, duration, playback state, and service/session owner.
3. Confirm whether the host's existing background playback service can survive detail-page destruction and whether it exposes a stable MediaSession.
4. Build a lifecycle-safe handoff adapter. Do not create a second ExoPlayer/IJK instance while the host decoder is active.
5. Add a compact mini-player surface only after the handoff can be proven not to interrupt audio.
6. Restore by media identity plus last known position; discard stale state when the media changes.

## Phase 2: listen-only presentation
1. Reuse the same active playback session and decoder.
2. Switch presentation to an audio-focused screen without stopping playback.
3. Keep seek, pause/resume, playback speed, queue/close actions consistent with the host session.
4. Verify Android media notification, headset buttons, lock-screen controls, and process recreation.

## Phase 3: speech-to-text captions
1. Define an ASR provider interface independently from subtitle styling and audio enhancement.
2. Prefer a local, on-device ASR model with explicit model download, storage estimate, language selection, and user-controlled execution. A cloud provider must be opt-in and disclose that audio is uploaded.
3. Feed bounded audio chunks from an authorized playback/audio pipeline; never silently record microphone input or capture unrelated app/system audio.
4. Produce timestamped segments, cache by media identity and model/language version, and align the active segment to the playback clock.
5. Handle unsupported languages, no speech, music-only content, network/model failure, seeking, and playback-speed changes.
6. Keep ASR off the UI thread, bound memory/CPU, and stop work when playback or the feature stops.

## Required validation before release
- Target host: Bilibili 9.25.0 on Android 15 / OriginOS 6, including the user's non-root NPatch environment.
- Verify no duplicate audio, no decoder restart, no playback-position jump, and no regression to the already-fixed floating-window touch coordinates.
- Test page exit/re-entry, app background/foreground, screen off, headset controls, seeking, speed changes, and process death.
- ASR acceptance: transcript content must come from spoken audio, each segment must have usable timestamps, and the active text must follow seek/playback position. Existing subtitle tracks alone do not satisfy this requirement.

Release policy
- Keep all new behavior opt-in until runtime compatibility and battery/memory impact are measured.
- Do not label the feature “complete” merely because the AI-subtitle or system-media-control flag was enabled.
- If the host does not expose a safe audio tap for ASR, stop and implement a separately permissioned/local pipeline rather than hooking arbitrary audio output.
