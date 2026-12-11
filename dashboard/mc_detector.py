#!/usr/bin/env python3
"""Detect running Minecraft Java/Forge/Fabric/NeoForge instances on the host.

Pure Python stdlib. Never injects into processes or reads secrets; it only
inspects process command lines for standard Minecraft launch arguments and
checks the resulting game directory for Observatory session files.
"""
from __future__ import annotations

import datetime as _dt
import json
import os
import re
import shlex
import shutil
import subprocess
import sys
from pathlib import Path
from typing import Any

MC_MARKERS = (
    "net.minecraft",
    "cpw.mods.bootstraplauncher",
    "net.minecraftforge",
    "net.neoforged",
    "net.fabricmc",
    "org.quiltmc",
    "com.mojang.authlib",
    "minecraft.client.main",
    "minecraft.server",
    "--gamedir",
    "--assetindex",
    "--fml.mcversion",
    "fml.ignoreinvalid",
)

MEM_RE = re.compile(r"^-Xm([xs])(\d+)([kKmMgG])$")
MC_VER_RE = re.compile(r"\b(1\.\d+(?:\.\d+)?)\b")


def _split_cmdline(cmdline: str) -> list[str]:
    if not cmdline:
        return []
    try:
        return shlex.split(cmdline, posix=(sys.platform != "win32"))
    except ValueError:
        return cmdline.split()


def _parse_mem_mb(tokens: list[str], kind: str) -> int | None:
    for tok in tokens:
        m = MEM_RE.match(tok)
        if m and m.group(1) == kind:
            val = int(m.group(2))
            unit = m.group(3).lower()
            if unit == "g":
                return val * 1024
            if unit == "m":
                return val
            if unit == "k":
                return max(1, val // 1024)
    return None


def _flag_value(tokens: list[str], *names: str) -> str | None:
    for i, tok in enumerate(tokens):
        low = tok.lower()
        for name in names:
            nl = name.lower()
            if low == nl and i + 1 < len(tokens):
                return tokens[i + 1].strip('"')
            if low.startswith(nl + "="):
                return tok.split("=", 1)[1].strip('"')
    return None


def _detect_launcher(cmdline: str, game_dir: str | None) -> str:
    hay = f"{cmdline} {game_dir or ''}".lower()
    if "prismlauncher" in hay:
        return "Prism Launcher"
    if "multimc" in hay:
        return "MultiMC"
    if "curseforge" in hay:
        return "CurseForge"
    if "modrinth" in hay or "com.modrinth" in hay:
        return "Modrinth App"
    if "atlauncher" in hay:
        return "ATLauncher"
    if "gdlauncher" in hay:
        return "GDLauncher"
    if "sklauncher" in hay:
        return "SKlauncher"
    if "tlauncher" in hay:
        return "TLauncher"
    if "runclient" in hay or "runserver" in hay or "forgegradle" in hay:
        return "Gradle Dev"
    if ".minecraft" in hay:
        return "Minecraft Launcher"
    return "Java / Custom"


def _infer_instance_name(game_dir: str | None, mc_version: str | None, cmdline: str) -> str:
    if game_dir:
        p = Path(game_dir)
        name = p.name
        # Prism/MultiMC stores files in <instance>/.minecraft or <instance>/minecraft
        if name.lower() in (".minecraft", "minecraft") and p.parent.name:
            parent_name = p.parent.name
            if parent_name.lower() not in ("instances", "roaming", "appdata", "users"):
                return parent_name
        if name and name.lower() not in (".minecraft", "minecraft"):
            return name
    if "runclient" in cmdline.lower():
        return "Dev Client (Gradle)"
    if "runserver" in cmdline.lower():
        return "Dev Server (Gradle)"
    return f"Minecraft {mc_version}" if mc_version else "Minecraft Instance"


def _detect_loader(cmdline: str, tokens: list[str]) -> tuple[str, str | None]:
    low = cmdline.lower()
    forge_ver = _flag_value(tokens, "--fml.forgeVersion")
    neo_ver = _flag_value(tokens, "--fml.neoForgeVersion")
    if neo_ver or "neoforged" in low:
        return "NeoForge", neo_ver
    if forge_ver or "minecraftforge" in low or "forge-" in low:
        return "Forge", forge_ver
    if "fabricmc" in low:
        return "Fabric", None
    if "quiltmc" in low:
        return "Quilt", None
    return "Vanilla", None


def _scan_game_dir(game_dir: str | None) -> dict[str, Any]:
    info: dict[str, Any] = {
        "observatory_mod": False,
        "latest_log": False,
        "sessions": [],
    }
    if not game_dir:
        return info
    gd = Path(game_dir)
    if not gd.is_dir():
        return info

    mods_dir = gd / "mods"
    if mods_dir.is_dir():
        info["observatory_mod"] = any(
            "observatory" in p.name.lower() and p.suffix.lower() == ".jar"
            for p in mods_dir.iterdir()
        )
    info["latest_log"] = (gd / "logs" / "latest.log").is_file()

    found: list[Path] = []
    for sub in (gd / "observatory" / "sessions", gd / "observatory", gd / "sessions"):
        if sub.is_dir():
            found.extend(sub.rglob("*.jsonl"))
    # Deduplicate and sort newest first
    seen: set[Path] = set()
    unique: list[Path] = []
    for p in sorted(found, key=lambda x: x.stat().st_mtime if x.exists() else 0, reverse=True):
        rp = p.resolve()
        if rp not in seen and rp.is_file():
            seen.add(rp)
            unique.append(rp)
    info["sessions"] = [
        {
            "file": f"{p.parent.name}/{p.name}" if p.name == "events.jsonl" else p.name,
            "bytes": p.stat().st_size,
            "rel": str(p.relative_to(gd.resolve())),
        }
        for p in unique[:10]
    ]
    return info


def parse_minecraft_process(
    pid: int,
    name: str,
    cmdline: str,
    started_at: str | None = None,
) -> dict[str, Any] | None:
    if not cmdline:
        return None
    low = cmdline.lower()
    if not any(m in low for m in MC_MARKERS):
        return None
    # Ignore unrelated build/IDE/wrapper Java processes
    if "gradlewrappermain" in low or "gradledaemon" in low:
        return None

    tokens = _split_cmdline(cmdline)
    is_server = (
        "nogui" in [t.lower() for t in tokens]
        or "net.minecraft.server" in low
        or "forgeserver" in low
        or "server.jar" in low
    )
    game_dir = _flag_value(tokens, "--gameDir", "-Dminecraft.applet.TargetDirectory")
    mc_version = _flag_value(tokens, "--fml.mcVersion", "--version")
    if mc_version and not MC_VER_RE.search(mc_version):
        m = MC_VER_RE.search(cmdline)
        if m:
            mc_version = m.group(1)
    elif not mc_version:
        m = MC_VER_RE.search(cmdline)
        mc_version = m.group(1) if m else None

    loader, loader_ver = _detect_loader(cmdline, tokens)
    launcher = _detect_launcher(cmdline, game_dir)
    instance_name = _infer_instance_name(game_dir, mc_version, cmdline)
    xmx_mb = _parse_mem_mb(tokens, "x")
    xms_mb = _parse_mem_mb(tokens, "s")
    gd_info = _scan_game_dir(game_dir)

    return {
        "pid": pid,
        "process_name": name,
        "kind": "server" if is_server else "client",
        "instance_name": instance_name,
        "launcher": launcher,
        "mc_version": mc_version,
        "loader": loader,
        "loader_version": loader_ver,
        "game_dir": game_dir,
        "xmx_mb": xmx_mb,
        "xms_mb": xms_mb,
        "observatory_mod": gd_info["observatory_mod"],
        "latest_log": gd_info["latest_log"],
        "sessions": gd_info["sessions"],
        "started_at": started_at,
    }


LAUNCHER_PROCS = {
    "modrinth app.exe": "Modrinth App",
    "prismlauncher.exe": "Prism Launcher",
    "multimc.exe": "MultiMC",
    "curseforge.exe": "CurseForge",
    "atlauncher.exe": "ATLauncher",
    "minecraft.exe": "Minecraft Launcher",
    "gdlauncher.exe": "GDLauncher",
}


def _list_java_processes_windows() -> tuple[list[tuple[int, str, str, str | None]], list[dict[str, Any]]]:
    ps_script = (
        "Get-CimInstance Win32_Process -Filter "
        "\"Name='java.exe' OR Name='javaw.exe' OR Name='Modrinth App.exe' "
        "OR Name='PrismLauncher.exe' OR Name='MultiMC.exe' OR Name='CurseForge.exe' "
        "OR Name='ATLauncher.exe' OR Name='Minecraft.exe' OR Name='GDLauncher.exe'\" "
        "| Select-Object ProcessId,Name,CommandLine,CreationDate "
        "| ConvertTo-Json -Compress"
    )
    creation_flags = getattr(subprocess, "CREATE_NO_WINDOW", 0)
    try:
        res = subprocess.run(
            ["powershell", "-NoProfile", "-NonInteractive", "-Command", ps_script],
            capture_output=True,
            text=True,
            timeout=5,
            creationflags=creation_flags,
        )
    except (OSError, subprocess.SubprocessError):
        return [], []
    raw = (res.stdout or "").strip()
    if not raw:
        return [], []
    try:
        data = json.loads(raw)
    except json.JSONDecodeError:
        return [], []
    if isinstance(data, dict):
        data = [data]
    java_out: list[tuple[int, str, str, str | None]] = []
    launchers: list[dict[str, Any]] = []
    seen_launchers: set[str] = set()
    for row in data:
        if not isinstance(row, dict):
            continue
        pid = row.get("ProcessId")
        name = str(row.get("Name") or "")
        cmd = str(row.get("CommandLine") or "")
        created = row.get("CreationDate")
        if not isinstance(pid, int):
            continue
        low_name = name.lower()
        if low_name in LAUNCHER_PROCS:
            lname = LAUNCHER_PROCS[low_name]
            if lname not in seen_launchers:
                seen_launchers.add(lname)
                launchers.append({"name": lname, "pid": pid, "process_name": name})
        elif cmd:
            java_out.append((pid, name or "java.exe", cmd, str(created) if created else None))
    return java_out, launchers


def _list_java_processes_posix() -> list[tuple[int, str, str, str | None]]:
    try:
        res = subprocess.run(
            ["ps", "-eo", "pid=,comm=,args="],
            capture_output=True,
            text=True,
            timeout=4,
        )
    except (OSError, subprocess.SubprocessError):
        return []
    out: list[tuple[int, str, str, str | None]] = []
    for line in (res.stdout or "").splitlines():
        parts = line.strip().split(None, 2)
        if len(parts) == 3 and "java" in parts[1].lower():
            try:
                out.append((int(parts[0]), parts[1], parts[2], None))
            except ValueError:
                continue
    return out


def detect_instances_and_launchers() -> tuple[list[dict[str, Any]], list[dict[str, Any]]]:
    if sys.platform == "win32":
        procs, launchers = _list_java_processes_windows()
    else:
        procs, launchers = _list_java_processes_posix(), []
    instances: list[dict[str, Any]] = []
    for pid, name, cmdline, created in procs:
        parsed = parse_minecraft_process(pid, name, cmdline, created)
        if parsed is not None:
            instances.append(parsed)
    return instances, launchers


def detect_instances() -> list[dict[str, Any]]:
    instances, _ = detect_instances_and_launchers()
    return instances


def resolve_instance_session(pid: int, rel_file: str) -> Path | None:
    """Safely resolve a session file belonging to a detected Minecraft instance."""
    if not rel_file or ".." in Path(rel_file).parts:
        return None
    for inst in detect_instances():
        if inst["pid"] != pid or not inst.get("game_dir"):
            continue
        gd = Path(inst["game_dir"]).resolve()
        for s in inst.get("sessions", []):
            if s.get("rel") == rel_file or s.get("file") == rel_file:
                cand = (gd / s["rel"]).resolve()
                try:
                    cand.relative_to(gd)
                except ValueError:
                    return None
                if cand.is_file() and cand.suffix.lower() == ".jsonl":
                    return cand
    return None


def clear_instance_sessions(pid: int | None = None) -> dict[str, Any]:
    """Safely remove recorded files/folders inside detected instance observatory/sessions dirs."""
    deleted_files = 0
    deleted_dirs = 0
    errors: list[str] = []
    seen_dirs: set[Path] = set()
    for inst in detect_instances():
        if pid is not None and inst.get("pid") != pid:
            continue
        gd_str = inst.get("game_dir")
        if not gd_str:
            continue
        gd = Path(gd_str).resolve()
        sess_root = (gd / "observatory" / "sessions").resolve()
        try:
            sess_root.relative_to(gd)
        except ValueError:
            continue
        if sess_root in seen_dirs or not sess_root.is_dir():
            continue
        seen_dirs.add(sess_root)
        for entry in list(sess_root.iterdir()):
            resolved = entry.resolve()
            try:
                resolved.relative_to(sess_root)
            except ValueError:
                continue
            try:
                if entry.is_dir() and not entry.is_symlink():
                    shutil.rmtree(resolved)
                    deleted_dirs += 1
                else:
                    entry.unlink()
                    deleted_files += 1
            except OSError as exc:
                errors.append(f"{entry.name}: {exc}")
    return {"deleted_files": deleted_files, "deleted_dirs": deleted_dirs, "errors": errors}


def snapshot() -> dict[str, Any]:
    instances, launchers = detect_instances_and_launchers()
    return {
        "detected_at": _dt.datetime.now(_dt.timezone.utc).isoformat(),
        "platform": sys.platform,
        "instances": instances,
        "launchers": launchers,
    }


if __name__ == "__main__":
    print(json.dumps(snapshot(), indent=2, ensure_ascii=False))
