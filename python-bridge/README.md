# PulseStream Python ytmusicapi Bridge

Run this lightweight HTTP server in PowerShell (or deploy it to Render / Google Cloud Run) so PulseStream can browse YouTube Music feeds, charts, song/video search, and Up Next radio queues directly through `ytmusicapi`.

## Quick Start in PowerShell (Local Testing)

```powershell
cd python-bridge
python -m venv .venv
.\.venv\Scripts\Activate.ps1
pip install -r requirements.txt

# Optional: protect your bridge with a secret token
$env:PULSESTREAM_API_TOKEN = "my-secret-token"

uvicorn server:app --host 0.0.0.0 --port 8000
```

Then open **PulseStream -> Account Settings -> Python ytmusicapi Bridge**:
- **Server URL**: `http://10.0.2.2:8000` (if running on the Android Emulator on the same PC) or your HTTPS cloud URL.
- **API Token**: `my-secret-token` (leave blank if you didn't set `PULSESTREAM_API_TOKEN`).
- Tap **Save & Test Connection**.

## Deploying to Cloud (For Using Anywhere on Any Phone)

Deploy the `python-bridge` folder to Render, Railway, or Google Cloud Run with start command:

```bash
uvicorn server:app --host 0.0.0.0 --port $PORT
```

Then paste your `https://...` URL into PulseStream's **Python ytmusicapi Bridge** settings.
