import asyncio
import html
import os
import re
import sys
from pathlib import Path

from telethon import TelegramClient

ABI_ORDER = {
    "arm64-v8a": 0,
    "armeabi-v7a": 1,
    "x86_64": 2,
    "x86": 3,
    "universal": 4,
}


def read_app_version() -> str:
    props = Path("gradle.properties")
    gradle = Path("TMessagesProj/build.gradle")
    ver_name = None
    ver_code = None
    if props.is_file():
        m = re.search(
            r"^\s*APP_VERSION_NAME\s*=\s*([^\s#]+)",
            props.read_text(encoding="utf-8", errors="ignore"),
            re.M,
        )
        if m:
            ver_name = m.group(1).strip()
    if gradle.is_file():
        m = re.search(
            r"\bverCode\s*=\s*(\d+)",
            gradle.read_text(encoding="utf-8", errors="ignore"),
        )
        if m:
            ver_code = m.group(1).strip()
    if ver_name and ver_code:
        return f"{ver_name} ({ver_code})"
    return ver_name or ""


def sort_by_abi(paths: list[Path]) -> list[Path]:
    def key(path: Path) -> tuple[int, str]:
        name = path.name.lower()
        for abi, rank in ABI_ORDER.items():
            if abi in name:
                return (rank, path.name)
        return (99, path.name)

    return sorted(paths, key=key)


def collect_apk_groups(artifacts_dir: Path) -> list[tuple[str, list[Path]]]:
    normal: list[Path] = []
    plugin: list[Path] = []
    for p in artifacts_dir.rglob("*.apk"):
        if not p.is_file():
            continue
        lower_name = p.name.lower()
        lower_parent = str(p.parent).lower()
        if "plugin" in lower_name or "plugin" in lower_parent:
            plugin.append(p)
        else:
            normal.append(p)

    groups: list[tuple[str, list[Path]]] = []
    if normal:
        groups.append(("Normal", sort_by_abi(normal)))
    if plugin:
        groups.append(("Plugin", sort_by_abi(plugin)))
    return groups


def build_caption(edition: str, apks: list[Path]) -> str:
    custom = (os.environ.get("TELEGRAM_CAPTION") or "").strip()
    channel = (os.environ.get("BUILD_CHANNEL") or "Build").strip()
    version = read_app_version()

    header = f"<b>NagramXF {html.escape(channel)} ({html.escape(edition)})</b>"
    if version:
        header += f" · <code>{html.escape(version)}</code>"

    if custom:
        caption = f"{header}\n\n{custom}"
        return caption[:1021] + "..." if len(caption) > 1024 else caption

    commit_id_raw = (os.environ.get("COMMIT_ID") or "").strip()
    commit_short = commit_id_raw[:7] if commit_id_raw else "unknown"
    repo = (os.environ.get("GITHUB_REPOSITORY") or "Keeperorowner/NagramXF").strip()
    commit_url = (
        f"https://github.com/{repo}/commit/{commit_id_raw}"
        if commit_id_raw
        else f"https://github.com/{repo}/commits"
    )
    commit_msg = (os.environ.get("COMMIT_MESSAGE") or "").strip()
    commit_subject = commit_msg.splitlines()[0] if commit_msg else ""

    lines = [header]
    if commit_subject:
        lines.append(f"<blockquote>{html.escape(commit_subject)}</blockquote>")
    lines.append(
        f'Commit: <a href="{html.escape(commit_url, quote=True)}"><code>{html.escape(commit_short)}</code></a>'
    )
    lines.append(f"Files: {len(apks)} APKs")

    caption = "\n".join(lines)
    if len(caption) > 1024:
        caption = caption[:1021] + "..."
    return caption


def parse_chat_id(raw: str) -> int | str:
    value = raw.strip()
    try:
        return int(value)
    except ValueError:
        return value


async def send_group(
    client: TelegramClient, chat_target: int | str, edition: str, apks: list[Path]
) -> None:
    caption = build_caption(edition, apks)
    for start in range(0, len(apks), 10):
        batch = [str(p) for p in apks[start : start + 10]]
        is_last_batch = start + 10 >= len(apks)
        captions = (
            [""] * (len(batch) - 1) + [caption] if is_last_batch else [""] * len(batch)
        )

        last_err: Exception | None = None
        for attempt in range(1, 4):
            try:
                await client.send_file(
                    chat_target,
                    file=batch,
                    caption=captions,
                    force_document=True,
                    parse_mode="html",
                    link_preview=False,
                )
                last_err = None
                break
            except Exception as exc:
                last_err = exc
                print(
                    f"[{edition}] Upload attempt {attempt}/3 failed: {type(exc).__name__}"
                )
                if attempt < 3:
                    await asyncio.sleep(5 * attempt)
        if last_err is not None:
            raise last_err


async def upload() -> None:
    api_id_raw = (os.environ.get("TG_API_ID") or "").strip()
    api_hash = (os.environ.get("TG_API_HASH") or "").strip()
    bot_token = (os.environ.get("TG_BOT_TOKEN") or "").strip()
    chat_id_raw = (os.environ.get("TG_CHAT_ID") or "").strip()
    artifacts_dir = Path(os.environ.get("ARTIFACTS_DIR") or "artifacts")

    missing = [
        name
        for name, val in (
            ("TG_API_ID", api_id_raw),
            ("TG_API_HASH", api_hash),
            ("TG_BOT_TOKEN", bot_token),
            ("TG_CHAT_ID", chat_id_raw),
        )
        if not val
    ]
    if missing:
        raise RuntimeError(f"Missing required Telegram secret(s): {', '.join(missing)}")

    groups = collect_apk_groups(artifacts_dir)
    if not groups:
        raise RuntimeError(f"No APK files found under {artifacts_dir}")

    for edition, apks in groups:
        print(f"Group [{edition}] ({len(apks)} APK(s)):")
        for apk in apks:
            size_mb = apk.stat().st_size / (1024 * 1024)
            print(f"  - {apk.name} ({size_mb:.1f} MB)")

    chat_target = parse_chat_id(chat_id_raw)
    client = TelegramClient("ci_bot", int(api_id_raw), api_hash)

    await client.start(bot_token=bot_token)
    try:
        for edition, apks in groups:
            await send_group(client, chat_target, edition, apks)
            print(f"Group [{edition}] uploaded successfully.")
        print("Telegram upload completed successfully.")
    finally:
        await client.disconnect()


if __name__ == "__main__":
    try:
        asyncio.run(upload())
    except Exception as exc:
        print(f"Error: {exc}", file=sys.stderr)
        sys.exit(1)
