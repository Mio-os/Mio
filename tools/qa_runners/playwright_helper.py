#!/usr/bin/env python3
"""Shared RAII headless Chromium + unlocked Mio Web UI helper for Python Playwright tracks."""

from __future__ import annotations

import json
import os
import shutil
import subprocess
from pathlib import Path
from typing import Any

from tools.qa_runners.common import REPO_ROOT, ManagedServer


def ensure_desktop_dist() -> Path:
    dist = REPO_ROOT / "desktop" / "dist"
    if (dist / "index.html").is_file():
        return dist
    pnpm = "pnpm.cmd" if os.name == "nt" else "pnpm"
    proc = subprocess.run(
        [pnpm, "build"],
        cwd=str(REPO_ROOT / "desktop"),
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        timeout=180,
        check=False,
    )
    if proc.returncode != 0 or not (dist / "index.html").is_file():
        raise RuntimeError(f"Failed to build desktop/dist:\n{proc.stdout[-1500:]}\n{proc.stderr[-1500:]}")
    return dist


def find_system_chrome() -> str | None:
    candidates = [
        r"C:\Program Files\Google\Chrome\Application\chrome.exe",
        r"C:\Program Files (x86)\Google\Chrome\Application\chrome.exe",
        r"C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe",
        r"C:\Program Files\Microsoft\Edge\Application\msedge.exe",
    ]
    for c in candidates:
        if Path(c).is_file():
            return c
    return shutil.which("chrome") or shutil.which("msedge") or shutil.which("chromium")


class ManagedWebUI:
    """RAII context launching isolated mio-server-rs (--web-dir desktop/dist) + headless Chromium."""

    def __init__(self, viewport: tuple[int, int] = (1440, 900), token: str = "qa-v3-web-tok") -> None:
        self.viewport = viewport
        self.token = token
        self.server: ManagedServer | None = None
        self.pw = None
        self.browser = None
        self.context = None
        self.page = None
        self.console_errors: list[str] = []
        self.page_errors: list[str] = []
        self.failed_5xx: list[str] = []
        self._saved_no_proxy: dict[str, str | None] = {}

    def __enter__(self) -> "ManagedWebUI":
        self._saved_no_proxy = {"NO_PROXY": os.environ.get("NO_PROXY"), "no_proxy": os.environ.get("no_proxy")}
        try:
            dist = ensure_desktop_dist()
            self.server = ManagedServer("rust", token=self.token, web_dir=dist, enable_tool_harness=True)
            self.server.__enter__()

            os.environ["NO_PROXY"] = "127.0.0.1,localhost"
            os.environ["no_proxy"] = "127.0.0.1,localhost"
            from playwright.sync_api import sync_playwright

            self.pw = sync_playwright().start()
            chrome = find_system_chrome()
            launch_kwargs: dict[str, Any] = {
                "headless": True,
                "args": ["--no-proxy-server", "--disable-gpu", "--no-first-run", "--no-default-browser-check"],
            }
            if chrome:
                launch_kwargs["executable_path"] = chrome
            try:
                self.browser = self.pw.chromium.launch(**launch_kwargs)
            except Exception:
                launch_kwargs.pop("executable_path", None)
                self.browser = self.pw.chromium.launch(**launch_kwargs)

            self.context = self.browser.new_context(viewport={"width": self.viewport[0], "height": self.viewport[1]})
            self.page = self.context.new_page()
            self.page.set_default_timeout(15000)

            self.page.on("console", lambda m: self.console_errors.append(m.text) if m.type == "error" else None)
            self.page.on("pageerror", lambda err: self.page_errors.append(str(err)))
            self.page.on("response", lambda r: self.failed_5xx.append(f"{r.status} {r.url}") if r.status >= 500 else None)

            resp = self.context.request.post(
                f"{self.server.base_url}/api/v1/auth/unlock",
                data=json.dumps({"passphrase": self.token, "remember": True}),
                headers={"Content-Type": "application/json"},
            )
            if not resp.ok:
                raise RuntimeError(f"Auto-unlock failed: HTTP {resp.status} {resp.text()}")

            self.page.goto(self.server.base_url + "/", wait_until="domcontentloaded")
            self.page.wait_for_function(
                "() => { const r = document.getElementById('root'); return Boolean(r && r.children.length > 0); }",
                timeout=12000,
            )
            self.page.wait_for_timeout(800)
            return self
        except Exception:
            self.__exit__(None, None, None)
            raise

    def __exit__(self, exc_type, exc, tb) -> None:
        for obj, method in ((self.context, "close"), (self.browser, "close"), (self.pw, "stop")):
            if obj is not None:
                try:
                    getattr(obj, method)()
                except Exception:
                    pass
        self.context = self.browser = self.pw = self.page = None
        if self.server is not None:
            self.server.__exit__(exc_type, exc, tb)
            self.server = None
        for k, prev in self._saved_no_proxy.items():
            if prev is None:
                os.environ.pop(k, None)
            else:
                os.environ[k] = prev
