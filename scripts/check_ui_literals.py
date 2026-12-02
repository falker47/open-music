#!/usr/bin/env python3
"""Fail when visible UI text is written in Kotlin instead of strings.xml.

F4 (#11) migrated Library, Player, queue, audio permission and notification
text to res/values (English, default) and res/values-it. This check scans the
migrated files and reports every string literal that reaches the user through
a UI call (Text, notifyUser, showSnackbar, ...) or a UI parameter
(contentDescription, title, placeholder, ...).

Text of Playlist, Google Drive and backup screens still lives in some of the
same files and belongs to F5 (#12). It is listed, occurrence by occurrence, in
scripts/ui-literals-baseline.txt. The baseline only shrinks: a new literal
fails, and an entry that no longer exists fails too (remove it). F5 empties the
baseline and extends MIGRATED_FILES to all of app/src/main/java.

Usage:
  python3 scripts/check_ui_literals.py          # self-test, then check
  python3 scripts/check_ui_literals.py --list   # print every UI literal found
"""
from __future__ import annotations

import json
import re
import sys
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SOURCES = ROOT / "app/src/main/java/app/openmusic"
BASELINE = ROOT / "scripts/ui-literals-baseline.txt"
MIGRATED_FILES = [
    "EmbeddedLyricsUi.kt",
    "MainActivity.kt",
    "MusicUi.kt",
    "PlaybackService.kt",
]

# Calls whose string arguments are shown to the user.
UI_CALLS = {
    "Text", "notifyUser", "showSnackbar", "makeText",
    "setTitle", "setSubtitle", "setArtist", "setDisplayTitle",
    "setContentTitle", "setContentText", "setTicker",
}
# Named arguments and assignment targets that hold visible text.
# "label" is left out on purpose: Compose animations use it as a debug name,
# and Material labels are `label = { Text(...) }`, already covered by Text.
UI_NAMES = {
    "contentDescription", "title", "description", "text", "placeholder",
    "buttonLabel", "secondaryButtonLabel", "actionLabel", "supportingText",
    "message", "busy",
}
# Local names such as rowLabel, actionName, missingTitles or cloudSyncError.
UI_SUFFIX = re.compile(r"[a-z0-9](Label|Title|Titles|Text|Message|Error|Description|Name)$")

# Parentheses after these words only group an expression.
GROUPING = {"return", "else", "in", "is", "as", "throw", "to", "and", "or"}

IDENT = re.compile(r"[A-Za-z_][A-Za-z0-9_]*")
CALLEE = re.compile(r"([A-Za-z_][A-Za-z0-9_]*)[ \t]*$")
CHAR = re.compile(r"'(\\u[0-9a-fA-F]{4}|\\.|[^\\'])'")
NAMED_ARG = re.compile(r"\s*([A-Za-z_][A-Za-z0-9_]*)\s*=(?!=)")
ASSIGNMENT = re.compile(
    r"[ \t]*(?:(?:val|var)\s+)?(?:[A-Za-z_][A-Za-z0-9_]*\.)*([A-Za-z_][A-Za-z0-9_]*)"
    r"\s*(?::\s*[A-Za-z_][A-Za-z0-9_.<>?]*\s*)?\+?=(?!=)")
CONTINUATION_START = re.compile(r"\s*(\.|\?\.|\?:|else\b|\+|-(?!>)|\*|/|&&|\|\||:)")
FORMAT = re.compile(r"%(\d+\$)?[-#+ 0,(]*\d*(\.\d+)?[a-zA-Z]")
ESCAPE = re.compile(r"\\(u[0-9a-fA-F]{4}|.)")
LETTER = re.compile(r"[^\W\d_]")


class Frame:
    def __init__(self, kind: str, callee: str | None):
        self.kind = kind          # "(" or "{" or "["
        self.callee = callee      # identifier before "(" (None for lambdas)
        self.name: str | None = None  # current named argument / assignment target


def ui_name(name: str | None) -> bool:
    return name is not None and (name in UI_NAMES or bool(UI_SUFFIX.search(name)))


def visible(text: str) -> bool:
    """True if the literal's own characters (not templates) contain a letter."""
    text = ESCAPE.sub(" ", text)
    text = FORMAT.sub(" ", text)
    return bool(LETTER.search(text))


def scan(source: str):
    """Yield (line, raw literal source, is_ui) for each string literal."""
    stack: list[Frame] = [Frame("{", None)]
    i, n, line = 0, len(source), 1
    statement_start = True

    def peek_names(at: int):
        frame = stack[-1]
        if frame.kind == "(":
            m = NAMED_ARG.match(source, at)
            frame.name = m.group(1) if m else None
        elif frame.kind == "{":
            m = ASSIGNMENT.match(source, at)
            frame.name = m.group(1) if m else None

    def ui_context() -> bool:
        # The innermost call or assignment decides. Lambdas ({ "a" }) and
        # grouping parentheses ("a" + (b)) pass the decision to their parent.
        for frame in reversed(stack):
            if frame.kind == "(" and (frame.callee is not None or frame.name is not None):
                return frame.callee in UI_CALLS or ui_name(frame.name)
            if frame.kind == "{" and frame.name is not None:
                return ui_name(frame.name)
        return False

    def read_string(start: int) -> tuple[int, str, list[tuple[int, int]]]:
        """Return (end index, raw text, template spans) of the literal at start."""
        raw = source.startswith('"""', start)
        j = start + (3 if raw else 1)
        templates = []
        while j < n:
            if raw and source.startswith('"""', j):
                # A raw string may end with extra quotes: """a""""
                end = j + 3
                while end < n and source[end] == '"':
                    end += 1
                return end, source[start + 3:end - 3], templates
            c = source[j]
            if not raw and c == "\\":
                j += 2
                continue
            if not raw and c == '"':
                return j + 1, source[start + 1:j], templates
            if c == "$" and j + 1 < n and source[j + 1] == "{":
                depth, k = 1, j + 2
                while k < n and depth:
                    if source[k] == '"':
                        k, _, _ = read_string(k)
                        continue
                    depth += {"{": 1, "}": -1}.get(source[k], 0)
                    k += 1
                templates.append((j - start, k - start))
                j = k
                continue
            if c == "$" and j + 1 < n and (source[j + 1].isalpha() or source[j + 1] == "_"):
                m = IDENT.match(source, j + 1)
                templates.append((j - start, m.end() - start))
                j = m.end()
                continue
            j += 1
        raise ValueError("unterminated string literal at line %d" % line)

    last = ""  # last four significant characters outside comments
    open_condition = False  # the line so far ends with if (...) / while (...)
    while i < n:
        c = source[i]
        if statement_start and stack[-1].kind == "{":
            peek_names(i)
            statement_start = False
        if c not in " \t\r\n" and not source.startswith("//", i) \
                and not source.startswith("/*", i):
            last = (last + c)[-4:]
            open_condition = False
        if source.startswith("//", i):
            i = source.find("\n", i)
            i = n if i < 0 else i
            continue
        if source.startswith("/*", i):
            depth, i = 1, i + 2
            while i < n and depth:
                if source.startswith("/*", i):
                    depth, i = depth + 1, i + 2
                elif source.startswith("*/", i):
                    depth, i = depth - 1, i + 2
                else:
                    line += source[i] == "\n"
                    i += 1
            continue
        if c == "'":
            # Char literal: 'a', '\n', 'A', '"'.
            m = CHAR.match(source, i)
            if m:
                i = m.end()
                last = (last + "''")[-4:]
                continue
        if c == '"':
            end, text, templates = read_string(i)
            offset = 3 if source.startswith('"""', i) else 1
            own = list(text)
            for a, b in templates:
                for k in range(a - offset, b - offset):
                    if 0 <= k < len(own):
                        own[k] = " "
            yield line, text, visible("".join(own)) and ui_context()
            line += source.count("\n", i, end)
            i = end
            last = (last + '""')[-4:]
            continue
        if c in "({[":
            callee = None
            if c == "(":
                m = CALLEE.search(source, max(0, i - 80), i)
                callee = m.group(1) if m and m.group(1) not in GROUPING else None
            stack.append(Frame(c, callee))
            if c == "(":
                peek_names(i + 1)
            elif c == "{":
                statement_start = True
            i += 1
            continue
        if c in ")}]":
            if len(stack) > 1:
                closed = stack.pop()
                open_condition = c == ")" and closed.callee in {"if", "while", "for"}
            i += 1
            continue
        if c == "," and stack[-1].kind == "(":
            peek_names(i + 1)
        elif c == ";" and stack[-1].kind == "{":
            statement_start = True
        elif c == "\n":
            line += 1
            if stack[-1].kind == "{":
                ends_open = open_condition or last == "else" or (
                    last[-1:] in tuple("=+-*/%&|?:,.(<!") and last[-2:] != "->")
                if not ends_open and not CONTINUATION_START.match(source, i + 1):
                    statement_start = True
        i += 1


def ui_literals(path: Path):
    for line, text, is_ui in scan(path.read_text(encoding="utf-8")):
        if is_ui:
            yield line, text


def self_test() -> None:
    sample = r'''
        // Text("Commento ignorato")
        /* Text("Blocco /* annidato */ ignorato") */
        val quote = '"'
        Text("Ciao mondo")
        Text(stringResource(R.string.hello))
        Text("--:--")
        Text("$count")
        Text("${a.size} · ${b}")
        Text("Musica ($count)")
        Icon(x, contentDescription = if (a) "Pausa" else "Riproduci")
        Icon(x, contentDescription = if (a)
            "Disattiva ripetizione"
            else "Ripeti brano", tint = Color.Red)
        Text(artist.ifBlank { "Artista sconosciuto" })
        notifyUser("Fatto: " + x)
        snackbar.showSnackbar(message, actionLabel = "Annulla")
        busy = "Lettura degli audio"
        latestAnalysis = "Libreria interna"
        val message = if (music) "Aggiunta a Musica"
            else "Spostata in Altri audio"
        val key = "chiave tecnica"
        AnimatedContent(targetState = s, label = "screenTransition") { }
        if (uri.scheme == "content") { }
        Log.d("OpenMusicPlayback", "state=$name")
        MusicEmptyState(title = "Nessun risultato", onAction = { search = "" })
        Text("""Raw ${'$'}x testo""")
        Entry(index = i, title = t ?: ("Brano " + (i + 1)), id = ("id" + i))
        fun f() {
            val name = when (state) {
                IDLE -> "idle"
                else -> "other"
            }
            items.map { item ->
                busy = "Verifica in corso"
            }
            Modifier.semantics {
                contentDescription = if (inMusic)
                    "Sposta in Altri audio"
                else "Sposta in Musica"
            }
            val rowLabel = when (state) {
                ADDED -> "Aggiunta"
                else -> null
            }
            val fileName = name ?: "audio-$id"
        }
    '''
    expected = [
        "Ciao mondo", "Musica ($count)", "Pausa", "Riproduci",
        "Disattiva ripetizione", "Ripeti brano", "Artista sconosciuto",
        "Fatto: ", "Annulla", "Lettura degli audio", "Aggiunta a Musica",
        "Spostata in Altri audio", "Nessun risultato", "Raw ${'$'}x testo",
        "Brano ", "Verifica in corso", "Sposta in Altri audio", "Sposta in Musica",
        "Aggiunta", "audio-$id",
    ]
    found = [text for _, text, is_ui in scan(sample) if is_ui]
    if found != expected:
        raise SystemExit("check_ui_literals self-test failed:\n  expected %s\n  found    %s"
                         % (expected, found))


def load_baseline() -> Counter:
    allowed: Counter = Counter()
    if not BASELINE.exists():
        return allowed
    for number, raw in enumerate(BASELINE.read_text(encoding="utf-8").splitlines(), 1):
        if not raw.strip() or raw.startswith("#"):
            continue
        name, _, literal = raw.partition("\t")
        if not literal:
            raise SystemExit("%s:%d: expected <file>TAB<json string>" % (BASELINE.name, number))
        allowed[(name, json.loads(literal))] += 1
    return allowed


def main(argv: list[str]) -> int:
    sys.stdout.reconfigure(encoding="utf-8")
    self_test()
    found: dict[tuple[str, str], list[int]] = {}
    for name in MIGRATED_FILES:
        for line, text in ui_literals(SOURCES / name):
            found.setdefault((name, text), []).append(line)
    if "--list" in argv:
        for (name, text), lines in sorted(found.items()):
            for line in lines:
                print("%s:%d\t%s" % (name, line, json.dumps(text, ensure_ascii=False)))
        return 0

    allowed = load_baseline()
    errors = 0
    for (name, text), lines in sorted(found.items()):
        extra = len(lines) - allowed.get((name, text), 0)
        for line in lines[len(lines) - extra:] if extra > 0 else []:
            errors += 1
            print("::error file=app/src/main/java/app/openmusic/%s,line=%d::"
                  "Hard-coded UI text %s: use stringResource/getString with keys in "
                  "res/values/strings.xml and res/values-it/strings.xml"
                  % (name, line, json.dumps(text, ensure_ascii=False)))
    for (name, text), count in sorted(allowed.items()):
        stale = count - len(found.get((name, text), []))
        if stale > 0:
            errors += 1
            print("::error file=scripts/ui-literals-baseline.txt::Stale baseline entry "
                  "(%d unused): %s %s. Remove it from the baseline."
                  % (stale, name, json.dumps(text, ensure_ascii=False)))
    total = sum(len(v) for v in found.values())
    print("UI literals: %d in %d migrated files, %d allowed by the F5 baseline, %d errors"
          % (total, len(MIGRATED_FILES), sum(allowed.values()), errors))
    return 1 if errors else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
