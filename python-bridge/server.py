import os
import re
from typing import Any, Optional

from fastapi import Depends, FastAPI, Header, HTTPException, Query
from fastapi.middleware.cors import CORSMiddleware
from ytmusicapi import YTMusic

app = FastAPI(title="PulseStream ytmusicapi Bridge", version="1.0.0")

app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_methods=["*"],
    allow_headers=["*"],
)

API_TOKEN = os.getenv("PULSESTREAM_API_TOKEN", "").strip()
AUTH_FILE = os.getenv("YTMUSIC_AUTH_FILE", "").strip()

ytmusic = YTMusic(AUTH_FILE) if AUTH_FILE and os.path.exists(AUTH_FILE) else YTMusic()

MOOD_QUERIES = {
    "all": "top music hits",
    "energize": "upbeat electronic dance hits",
    "relax": "lofi chill acoustic music",
    "workout": "workout gym pump music",
    "focus": "instrumental ambient focus music",
    "commute": "indie pop feel good music",
    "party": "dance club party hits",
}


def verify_token(authorization: Optional[str] = Header(default=None)) -> None:
    if not API_TOKEN:
        return
    if not authorization or not authorization.startswith("Bearer "):
        raise HTTPException(status_code=401, detail="Missing Bearer token")
    provided = authorization.removeprefix("Bearer ").strip()
    if provided != API_TOKEN:
        raise HTTPException(status_code=401, detail="Invalid API token")


def parse_duration_ms(raw_item: dict[str, Any]) -> int:
    seconds = raw_item.get("duration_seconds")
    if isinstance(seconds, (int, float)) and seconds > 0:
        return int(seconds * 1000)

    duration_text = raw_item.get("duration") or ""
    if isinstance(duration_text, str) and ":" in duration_text:
        parts = [p for p in duration_text.split(":") if p.isdigit()]
        if len(parts) == 2:
            return (int(parts[0]) * 60 + int(parts[1])) * 1000
        if len(parts) == 3:
            return (int(parts[0]) * 3600 + int(parts[1]) * 60 + int(parts[2])) * 1000
    return 210_000


def best_thumbnail(raw_item: dict[str, Any]) -> str:
    thumbs = raw_item.get("thumbnails") or raw_item.get("thumbnail") or []
    if isinstance(thumbs, dict):
        thumbs = thumbs.get("thumbnails") or []
    if isinstance(thumbs, list) and thumbs:
        url = thumbs[-1].get("url", "")
        if url.startswith("//"):
            return "https:" + url
        return url
    return ""


def format_artists(raw_item: dict[str, Any]) -> str:
    artists = raw_item.get("artists") or []
    if isinstance(artists, list) and artists:
        names = [a.get("name", "").strip() for a in artists if isinstance(a, dict) and a.get("name")]
        if names:
            return ", ".join(names)
    author = raw_item.get("author") or raw_item.get("artist") or ""
    return str(author).strip() or "YouTube Music Artist"


def normalize_track(raw_item: dict[str, Any], category: str = "Music") -> Optional[dict[str, Any]]:
    if not isinstance(raw_item, dict):
        return None
    video_id = raw_item.get("videoId")
    if not video_id or not isinstance(video_id, str):
        return None

    title = str(raw_item.get("title") or "Untitled Track").strip()
    album_obj = raw_item.get("album")
    album_name = album_obj.get("name", "") if isinstance(album_obj, dict) else str(album_obj or "")
    result_type = str(raw_item.get("resultType") or raw_item.get("videoType") or "").lower()
    has_video = result_type in ("video", "music_video_type_omv", "music_video_type_ugc") or bool(
        raw_item.get("views")
    )
    views = str(raw_item.get("views") or "").strip()
    if views and "view" not in views.lower():
        views = f"{views} views"

    return {
        "videoId": video_id,
        "title": title,
        "artist": format_artists(raw_item),
        "album": album_name,
        "thumbnailUrl": best_thumbnail(raw_item),
        "durationMs": parse_duration_ms(raw_item),
        "hasVideo": has_video,
        "viewCountText": views,
        "category": category,
        # Optional: if you later integrate direct audio stream resolution in your backend,
        # populate "streamUrl" here and the Android app will automatically use Media3 ExoPlayer.
        "streamUrl": raw_item.get("streamUrl"),
        "videoUrl": raw_item.get("videoUrl"),
    }


@app.get("/health", dependencies=[Depends(verify_token)])
def health() -> dict[str, Any]:
    return {
        "ok": True,
        "library": "ytmusicapi",
        "authenticated": bool(AUTH_FILE and os.path.exists(AUTH_FILE)),
    }


@app.get("/feed", dependencies=[Depends(verify_token)])
def get_feed(mood: str = Query(default="all")) -> dict[str, Any]:
    mood_key = re.sub(r"[^a-z]", "", mood.lower()) or "all"
    items: list[dict[str, Any]] = []

    if mood_key == "all":
        try:
            home_sections = ytmusic.get_home(limit=6)
            for section in home_sections:
                sec_title = section.get("title") or "Home"
                for entry in section.get("contents", []):
                    normalized = normalize_track(entry, category=sec_title)
                    if normalized:
                        items.append(normalized)
        except Exception:
            items = []

    if not items:
        query = MOOD_QUERIES.get(mood_key, MOOD_QUERIES["all"])
        raw_results = ytmusic.search(query=query, filter="songs", limit=20)
        for entry in raw_results:
            normalized = normalize_track(entry, category=mood.capitalize())
            if normalized:
                items.append(normalized)

    deduped = list({item["videoId"]: item for item in items}.values())
    return {"items": deduped[:25]}


@app.get("/charts", dependencies=[Depends(verify_token)])
def get_charts(country: str = Query(default="US")) -> dict[str, Any]:
    charts = ytmusic.get_charts(country=country.upper()[:2] or "US")
    items: list[dict[str, Any]] = []

    for section_key in ("songs", "videos", "trending"):
        section = charts.get(section_key)
        entries = section.get("items", []) if isinstance(section, dict) else []
        for entry in entries:
            normalized = normalize_track(entry, category="Chart")
            if normalized:
                if section_key == "videos":
                    normalized["hasVideo"] = True
                items.append(normalized)

    if not items:
        for entry in ytmusic.search(query="top music charts", filter="songs", limit=20):
            normalized = normalize_track(entry, category="Chart")
            if normalized:
                items.append(normalized)

    deduped = list({item["videoId"]: item for item in items}.values())
    return {"items": deduped[:25]}


@app.get("/search", dependencies=[Depends(verify_token)])
def search_music(
    q: str = Query(..., min_length=1),
    filter: Optional[str] = Query(default=None),
) -> dict[str, Any]:
    yt_filter = filter if filter in ("songs", "videos") else None
    raw_results = ytmusic.search(query=q, filter=yt_filter, limit=25)
    items: list[dict[str, Any]] = []
    for entry in raw_results:
        normalized = normalize_track(entry, category="Search")
        if normalized:
            if yt_filter == "videos":
                normalized["hasVideo"] = True
            items.append(normalized)
    return {"items": items}


@app.get("/radio", dependencies=[Depends(verify_token)])
def get_radio(videoId: str = Query(..., min_length=1)) -> dict[str, Any]:
    watch = ytmusic.get_watch_playlist(videoId=videoId, radio=True, limit=20)
    items: list[dict[str, Any]] = []
    for entry in watch.get("tracks", []):
        normalized = normalize_track(entry, category="Radio")
        if normalized:
            items.append(normalized)
    return {"items": items}
