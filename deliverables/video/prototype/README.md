# Prototype demo video

`sovereign-rescue-prototype-demo.mp4` — 1:43, 1600x900, H.264.

This is a recording of the working prototype, not an animation. It is produced by driving the
real React dashboard against the real platform API with Playwright, so every dependency, score
and evidence record shown on screen was computed by the engine during the take.

This is deliberately different from the cinematic in `deliverables/video/`. That piece sells the
idea; this one shows the software running.

## Re-recording it

Requires the platform API running and reachable.

```powershell
# 1. Start the API (port 8091 here because another process squats on 8090 on this machine)
cd <repo root>
docker run -d --name rescueapi -p 8091:8090 -e SERVER_ADDRESS=0.0.0.0 `
  -v "${PWD}:/src" -w /src eclipse-temurin:21-jre `
  java -jar /src/app/sovereign-rescue-api/target/sovereign-rescue-api-1.0.0.jar

# 2. Optional: start from an empty inventory so the video opens on a clean slate
Remove-Item data\metadata.json -ErrorAction SilentlyContinue
docker restart rescueapi

# 3. Record
cd app\sovereign-rescue-dashboard
$env:RESCUE_API_URL = "http://localhost:8091"
npm run demo:video
```

The raw take lands in `app/sovereign-rescue-dashboard/demo-output/.../video.webm` (gitignored).
Convert it to the published MP4 with any ffmpeg:

```powershell
ffmpeg -y -i <video.webm> -c:v libx264 -preset slow -crf 21 -pix_fmt yuv420p `
  -movflags +faststart deliverables\video\prototype\sovereign-rescue-prototype-demo.mp4
```

No system ffmpeg? `pip install imageio-ffmpeg` provides a full build; Playwright's own bundled
ffmpeg is stripped down and cannot encode H.264.

## Notes

- The namespace is read out of the manifest rather than hard-coded. Importing under a namespace
  that does not match the manifest makes discovery correctly exclude every object, which looks
  like a failure but is not one.
- The run is a simulation. The video says so, repeatedly, because the product does.
- Captions are injected by the spec, so re-recording picks up any wording change automatically.
  Edit them in `tests/demo/walkthrough.spec.js`.
- There is no audio track. Add voice-over in your editor, or present it live while it plays.
