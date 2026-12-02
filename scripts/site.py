#!/usr/bin/env python3
"""GitHub Pages site of Open Music (docs/site), see docs/DECISIONS.md.

  python3 scripts/site.py build           render docs/site/privacy/index.html from PRIVACY.md
  python3 scripts/site.py check           CI: pages, both languages, policy facts, app URL
  python3 scripts/site.py check --live    also HTTP 200 and published copy == docs/site
  python3 scripts/site.py publish         push docs/site of HEAD to the gh-pages branch

PRIVACY.md is the only source of the policy text: the privacy page is generated
from it and `check` fails when the committed page is stale. Python stdlib only.
"""
from __future__ import annotations

import argparse
import html
import re
import subprocess
import sys
import urllib.error
import urllib.request
from html.parser import HTMLParser
from pathlib import Path
from urllib.parse import urlsplit

ROOT = Path(__file__).resolve().parent.parent
SITE = ROOT / "docs" / "site"
POLICY = ROOT / "PRIVACY.md"
PRIVACY_PAGE = SITE / "privacy" / "index.html"
APP_LINKS = ROOT / "app/src/main/java/app/openmusic/AboutLinks.kt"
BASE_URL = "https://falker47.github.io/open-music/"
PAGES_BRANCH = "gh-pages"
LANGS = {"Italiano": "it", "English": "en"}
CONTACT_HEADINGS = {"Contatti", "Contact"}

# page -> minimum characters of visible text in each language section
PAGES = {"index.html": 150, "privacy/index.html": 2500}
# Facts the policy must state in BOTH languages (issue #9, docs/SPEC.md).
POLICY_FACTS = ("drive.appdata", "drive.file", "Auto Backup", "Google Drive")
PLACEHOLDER = re.compile(r"TODO|TBD|XXX|\{\{|\}\}|lorem ipsum", re.IGNORECASE)
VOID = {"area", "base", "br", "col", "embed", "hr", "img", "input", "link",
        "meta", "source", "track", "wbr"}
# Elements that make the browser fetch something (plain <a> links do not).
FETCHING = {"script": "src", "img": "src", "iframe": "src", "source": "src",
            "video": "src", "audio": "src", "embed": "src", "object": "data",
            "link": "href"}

PAGE_TEMPLATE = """<!doctype html>
<html lang="it">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Open Music · Privacy</title>
<meta name="description" content="Informativa sulla privacy di Open Music · Open Music privacy policy">
<link rel="stylesheet" href="../style.css">
</head>
<body>
<header class="top">
<a class="brand" href="../">Open Music</a>
<nav><a href="#italiano">Italiano</a> <a href="#english">English</a></nav>
</header>
<main class="policy">
{body}
</main>
<footer><a href="../">Open Music</a> · <a href="https://github.com/falker47/open-music">GitHub</a> · MIT</footer>
</body>
</html>
"""


# ---------------------------------------------------------------- build

def inline(text: str) -> str:
    """Markdown inline subset: `code`, **bold**, [text](url)."""
    out = html.escape(text, quote=False)
    out = re.sub(r"`([^`]+)`", r"<code>\1</code>", out)
    out = re.sub(r"\*\*([^*]+)\*\*", r"<strong>\1</strong>", out)
    return re.sub(r"\[([^\]]+)\]\(([^)\s]+)\)",
                  lambda m: f'<a href="{m[2].replace(chr(34), "&quot;")}">{m[1]}</a>', out)


def render_policy(markdown: str) -> str:
    """PRIVACY.md -> privacy page. `## Italiano`/`## English` become lang sections;
    `### Contatti`/`### Contact` gets class="contact"; the intro is dropped (the
    page header replaces it)."""
    out: list[str] = []
    para: list[str] = []
    items: list[str] = []
    open_lang = open_sub = False

    def flush() -> None:
        if para:
            out.append(f"<p>{inline(' '.join(para))}</p>")
            para.clear()
        if items:
            out.append("<ul>\n" + "\n".join(f"<li>{inline(i)}</li>" for i in items) + "\n</ul>")
            items.clear()

    def close(level: str) -> None:
        nonlocal open_lang, open_sub
        flush()
        if open_sub:
            out.append("</section>")
            open_sub = False
        if level == "lang" and open_lang:
            out.append("</section>")
            open_lang = False

    for line in markdown.splitlines():
        if line.startswith("## "):
            close("lang")
            name = line[3:].strip()
            if name not in LANGS:
                raise ValueError(f"PRIVACY.md: unexpected section {name!r}")
            out.append(f'<section lang="{LANGS[name]}" id="{name.lower()}">\n<h2>{name}</h2>')
            open_lang = True
        elif not open_lang:
            continue  # title and intro: replaced by the page header
        elif line.startswith("### "):
            close("sub")
            heading = line[4:].strip()
            css = ' class="contact"' if heading in CONTACT_HEADINGS else ""
            out.append(f"<section{css}>\n<h3>{inline(heading)}</h3>")
            open_sub = True
        elif line.startswith("- "):
            if para:
                flush()
            items.append(line[2:].strip())
        elif line.startswith("  ") and items and line.strip():
            items[-1] += " " + line.strip()
        elif not line.strip():
            flush()
        elif line.startswith("#"):
            raise ValueError(f"PRIVACY.md: unsupported heading {line!r}")
        else:
            if items:
                flush()
            para.append(line.strip())
    close("lang")
    return PAGE_TEMPLATE.format(body="\n".join(out))


def build() -> int:
    PRIVACY_PAGE.parent.mkdir(parents=True, exist_ok=True)
    PRIVACY_PAGE.write_text(render_policy(POLICY.read_text("utf-8")), "utf-8", newline="\n")
    print(f"Wrote {PRIVACY_PAGE.relative_to(ROOT).as_posix()}")
    return 0


# ---------------------------------------------------------------- check

class Page(HTMLParser):
    """Visible text per explicit language section, links and fetched resources."""

    def __init__(self) -> None:
        super().__init__(convert_charrefs=True)
        self.stack: list[tuple[str, str | None, str]] = []  # (tag, lang, class)
        self.text: dict[str, list[str]] = {lang: [] for lang in LANGS.values()}
        self.links: list[tuple[str | None, str]] = []
        self.contacts: dict[str, list[str]] = {lang: [] for lang in LANGS.values()}
        self.fetches: list[str] = []
        self.html_lang: str | None = None
        self.title = ""

    def lang(self) -> str | None:
        return next((lang for _, lang, _ in reversed(self.stack) if lang), None)

    def handle_starttag(self, tag, attrs):
        a = {key: value or "" for key, value in attrs}
        if tag == "html":
            self.html_lang = a.get("lang")
        attr = FETCHING.get(tag)
        if attr and re.match(r"^\s*(https?:)?//", a.get(attr, ""), re.IGNORECASE):
            self.fetches.append(f"<{tag} {attr}={a[attr]}>")
        if tag in VOID:
            return
        self.stack.append((tag, a.get("lang") if tag != "html" else None, a.get("class", "")))
        if tag == "a" and a.get("href"):
            self.links.append((self.lang(), a["href"]))
            classes = " ".join(cls for _, _, cls in self.stack).split()
            if "contact" in classes and self.lang():
                self.contacts[self.lang()].append(a["href"])

    def handle_endtag(self, tag):
        if tag in VOID:
            return
        while self.stack and self.stack.pop()[0] != tag:
            pass

    def handle_data(self, data):
        tags = [tag for tag, _, _ in self.stack]
        if "title" in tags:
            self.title += data
        if tags and tags[-1] in ("style", "script"):
            if re.search(r"url\(\s*['\"]?(https?:)?//|@import", data, re.IGNORECASE):
                self.fetches.append("CSS url() or @import")
            return
        if self.lang() in self.text:
            self.text[self.lang()].append(data)

    def visible(self, lang: str) -> str:
        return re.sub(r"\s+", " ", " ".join(self.text[lang])).strip()


def check_page(name: str, source: str, errors: list[str]) -> Page:
    page = Page()
    page.feed(source)
    page.close()
    if page.html_lang not in LANGS.values():
        errors.append(f"{name}: <html lang> must be it or en, found {page.html_lang!r}")
    if not page.title.strip():
        errors.append(f"{name}: missing <title>")
    if '<meta name="viewport"' not in source:
        errors.append(f"{name}: missing viewport meta tag")
    for lang in LANGS.values():
        size = len(page.visible(lang))
        if size < PAGES[name]:
            errors.append(f"{name}: '{lang}' section has {size} characters, needs {PAGES[name]}")
    errors.extend(f"{name}: loads from another host: {f}" for f in page.fetches)
    if PLACEHOLDER.search(source):
        errors.append(f"{name}: placeholder {PLACEHOLDER.search(source)[0]!r}")
    return page


def check_pages(pages: dict[str, str], errors: list[str]) -> None:
    parsed = {name: check_page(name, source, errors) for name, source in pages.items()}
    home, privacy = parsed["index.html"], parsed["privacy/index.html"]
    for lang in LANGS.values():
        hrefs = [href for link_lang, href in home.links if link_lang == lang]
        if "privacy/" not in hrefs:
            errors.append(f"index.html: '{lang}' section must link to privacy/")
        if not any(h.startswith("https://github.com/falker47/open-music") for h in hrefs):
            errors.append(f"index.html: '{lang}' section must link to the source code")
        text = privacy.visible(lang)
        errors.extend(f"privacy/index.html: '{lang}' section does not state {fact!r}"
                      for fact in POLICY_FACTS if fact not in text)
        if not any(h.startswith(("mailto:", "https://")) for h in privacy.contacts[lang]):
            errors.append(f"privacy/index.html: '{lang}' section has no contact link")


def app_privacy_url(errors: list[str]) -> str | None:
    found = re.findall(r'PRIVACY_POLICY_URL\s*=\s*"([^"]+)"', APP_LINKS.read_text("utf-8")) \
        if APP_LINKS.is_file() else []
    if len(found) != 1:
        errors.append("AboutLinks.kt must define PRIVACY_POLICY_URL exactly once")
        return None
    url, parts, base = found[0], urlsplit(found[0]), urlsplit(BASE_URL)
    if (parts.scheme, parts.netloc) != (base.scheme, base.netloc) \
            or not parts.path.startswith(base.path):
        errors.append(f"app privacy URL {url} is not under {BASE_URL}")
        return url
    rel = parts.path[len(base.path):]
    if rel + ("index.html" if rel.endswith("/") or not rel else "") not in PAGES:
        errors.append(f"app privacy URL {url} is not a page of docs/site")
    return url


def check_local(errors: list[str]) -> dict[str, str]:
    pages = {name: (SITE / name).read_text("utf-8")
             for name in PAGES if (SITE / name).is_file()}
    errors.extend(f"missing page docs/site/{name}" for name in PAGES if name not in pages)
    if not (SITE / ".nojekyll").is_file():
        errors.append("missing docs/site/.nojekyll (plain HTML, no Jekyll build)")
    if not POLICY.is_file():
        errors.append("missing PRIVACY.md")
        return pages
    policy = POLICY.read_text("utf-8")
    for name in LANGS:
        if f"\n## {name}\n" not in policy:
            errors.append(f"PRIVACY.md: missing section '## {name}'")
    errors.extend(f"PRIVACY.md: {fact!r} must appear in both languages"
                  for fact in POLICY_FACTS if policy.count(fact) < 2)
    if PLACEHOLDER.search(policy):
        errors.append(f"PRIVACY.md: placeholder {PLACEHOLDER.search(policy)[0]!r}")
    url = app_privacy_url(errors)
    if url and url not in policy:
        errors.append(f"PRIVACY.md must link the published page {url}")
    try:
        if pages.get("privacy/index.html") != render_policy(policy):
            errors.append("docs/site/privacy/index.html is stale: run scripts/site.py build")
    except ValueError as error:
        errors.append(str(error))
    if len(pages) == len(PAGES):
        check_pages(pages, errors)
    return pages


def check_live(base: str, local: dict[str, str], errors: list[str]) -> None:
    base = base if base.endswith("/") else base + "/"
    published = {}
    for name in PAGES:
        url = base + name.removesuffix("index.html")
        request = urllib.request.Request(url, headers={"User-Agent": "open-music-site-check"})
        try:
            with urllib.request.urlopen(request, timeout=30) as response:
                status, body = response.status, response.read().decode("utf-8")
        except urllib.error.HTTPError as error:
            status, body = error.code, ""
        print(f"HTTP {status} {url}")
        if status != 200:
            errors.append(f"{url} answered HTTP {status}, expected 200")
            continue
        published[name] = body
        if body != local.get(name):
            errors.append(f"{url} differs from docs/site/{name}: run scripts/site.py publish")
    if len(published) == len(PAGES):
        check_pages(published, errors)


def check(live: str | None) -> int:
    errors: list[str] = []
    local = check_local(errors)
    if live:
        check_live(live, local, errors)
    for error in errors:
        print(f"::error::{error}")
    if errors:
        return 1
    print(f"Site OK: {', '.join(PAGES)} in Italian and English" + (f", live at {live}" if live else ""))
    return 0


# ---------------------------------------------------------------- publish

def git(*args: str) -> str:
    return subprocess.run(["git", *args], cwd=ROOT, check=True, text=True,
                          stdout=subprocess.PIPE).stdout.strip()


def publish(remote: str) -> int:
    if git("status", "--porcelain", "--", "docs/site", "PRIVACY.md"):
        print("::error::commit docs/site and PRIVACY.md first: publish uses HEAD")
        return 1
    if check(None):
        return 1
    # Deterministic split of docs/site history: later publishes fast-forward.
    split = git("subtree", "split", "--prefix=docs/site", "HEAD")
    git("push", remote, f"{split}:refs/heads/{PAGES_BRANCH}")
    print(f"Published docs/site of {git('rev-parse', '--short', 'HEAD')} "
          f"to {remote}/{PAGES_BRANCH} ({split[:12]})")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description="Open Music GitHub Pages site")
    sub = parser.add_subparsers(dest="command", required=True)
    sub.add_parser("build", help="render the privacy page from PRIVACY.md")
    check_cmd = sub.add_parser("check", help="check docs/site (and the live site)")
    check_cmd.add_argument("--live", nargs="?", const=BASE_URL, metavar="BASE_URL")
    publish_cmd = sub.add_parser("publish", help=f"push docs/site to {PAGES_BRANCH}")
    publish_cmd.add_argument("--remote", default="origin")
    args = parser.parse_args()
    if args.command == "build":
        return build()
    if args.command == "check":
        return check(args.live)
    return publish(args.remote)


if __name__ == "__main__":
    sys.exit(main())
