"""Load Boundless: Quests questpacks the way the mod (12.1) does.

Shared by check_book.py and tree_layout.py. Standard library only.

A *questpack* is a folder holding `boundless/pack.json` and quest roots at
`data/<ns>/quests/` (also accepted: `<ns>/quests/` and `quests/`). Under a
quest root:

* `categories/*.json`            categories (need an "id")
* `sub-category/*.json` (also `subcategories/`, `sub_category/`,
  `subcategory/`)                 sub-categories
* every other `*.json`           a quest, except `example.json` / `_example.json`

`load(path)` accepts a questpack, a `config/boundless/questpacks` folder, a
game/instance folder (holding `config/boundless/questpacks`), or a folder of
questpacks, and returns a Book.
"""
import json
import sys
from dataclasses import dataclass, field
from pathlib import Path

sys.dont_write_bytecode = True

SUBCAT_DIRS = ("sub-category", "subcategories", "sub_category", "subcategory")
IGNORED_NAMES = ("example.json", "_example.json")


@dataclass
class Entry:
    kind: str            # "category", "subcategory" or "quest"
    id: str
    data: dict
    path: Path           # file on disk
    sort_key: str        # "quests/<relative path>" lower-cased, as the mod sorts
    pack: Path           # questpack root

    @property
    def category(self):
        return str(self.data.get("category") or "").strip()


@dataclass
class Book:
    packs: list = field(default_factory=list)
    categories: dict = field(default_factory=dict)     # id -> Entry
    subcategories: list = field(default_factory=list)  # Entry list
    quests: dict = field(default_factory=dict)         # id -> Entry
    errors: list = field(default_factory=list)         # (path, message)
    duplicates: list = field(default_factory=list)     # (kind, id, first path, second path)

    def quests_in(self, category_id):
        qs = [q for q in self.quests.values() if q.category.lower() == category_id.lower()]
        return sorted(qs, key=lambda q: (q.sort_key, q.id))

    def subcategories_for(self, category_id):
        """Sub-category entries that apply to a category, in list order."""
        subs = [s for s in self.subcategories
                if not s.category or s.category.lower() == category_id.lower()]
        return sorted(subs, key=lambda s: (s.sort_key, str(s.data.get("name") or s.id).lower()))


def deps(quest):
    """A quest's dependencies as a list (the mod accepts a string or a list)."""
    raw = quest.data.get("dependencies")
    if isinstance(raw, list):
        out = [str(d).strip() for d in raw if isinstance(d, (str, int, float)) and str(d).strip()]
    elif isinstance(raw, (str, int, float)) and str(raw).strip():
        out = [str(raw).strip()]
    else:
        out = []
    return list(dict.fromkeys(out))


def subcategory_of(quest):
    for key in ("sub-category", "sub_category", "subCategory"):
        val = quest.data.get(key)
        if isinstance(val, str) and val.strip():
            return val.strip()
    return ""


def as_int(value, default=-1):
    try:
        return int(float(value))
    except (TypeError, ValueError):
        return default


def as_bool(value):
    if isinstance(value, bool):
        return value
    return str(value).strip().lower() == "true"


def _packs_in(folder):
    if not folder.is_dir():
        return []
    return [p for p in sorted(folder.iterdir())
            if p.is_dir() and not p.name.startswith(".")
            and not p.name.endswith((".upload", ".tmp", ".temp"))
            and ((p / "boundless" / "pack.json").is_file() or _quest_roots(p))]


def find_questpacks(path):
    path = Path(path).resolve()
    if (path / "boundless" / "pack.json").is_file() or (path / "pack.mcmeta").is_file():
        return [path]
    game_packs = _packs_in(path / "config" / "boundless" / "questpacks")
    if game_packs:
        return game_packs
    if _quest_roots(path):  # a questpack without pack.json
        return [path]
    return _packs_in(path)  # a folder of questpacks


def _quest_roots(pack):
    roots = []
    if (pack / "quests").is_dir():
        roots.append((pack.name, pack / "quests"))
    for base in (pack / "data", pack):
        if not base.is_dir():
            continue
        for ns_dir in sorted(base.iterdir()):
            skip = ("data", "quests", "boundless") if base == pack else ()
            if ns_dir.is_dir() and ns_dir.name not in skip and (ns_dir / "quests").is_dir():
                roots.append((ns_dir.name, ns_dir / "quests"))
    return roots


def _read(path, book):
    try:
        with open(path, encoding="utf-8") as fh:
            data = json.load(fh)
    except (OSError, ValueError) as exc:
        book.errors.append((path, f"invalid JSON: {exc}"))
        return None
    if not isinstance(data, dict):
        book.errors.append((path, "top level is not a JSON object"))
        return None
    return data


def load(path):
    book = Book()
    for pack in find_questpacks(path):
        book.packs.append(pack)
        for _ns, root in _quest_roots(pack):
            for file in sorted(root.rglob("*.json")):
                rel = file.relative_to(root).as_posix()
                parts = rel.lower().split("/")
                if file.name.lower() in IGNORED_NAMES:
                    continue
                data = _read(file, book)
                if data is None:
                    continue
                sort_key = ("quests/" + rel).lower()
                if parts[0] == "categories":
                    cid = str(data.get("id") or "").strip()
                    if not cid:
                        book.errors.append((file, "category without \"id\" (the mod skips it)"))
                        continue
                    entry = Entry("category", cid, data, file, sort_key, pack)
                    if cid in book.categories:
                        book.duplicates.append(("category", cid, book.categories[cid].path, file))
                    book.categories[cid] = entry
                elif any(p in SUBCAT_DIRS for p in parts[:-1]):
                    sid = str(data.get("id") or "").strip()
                    if not sid:
                        book.errors.append((file, "sub-category without \"id\" (the mod skips it)"))
                        continue
                    book.subcategories.append(Entry("subcategory", sid, data, file, sort_key, pack))
                else:
                    qid = str(data.get("id") or "").strip() or file.stem
                    entry = Entry("quest", qid, data, file, sort_key, pack)
                    if qid in book.quests:
                        book.duplicates.append(("quest", qid, book.quests[qid].path, file))
                    book.quests[qid] = entry
    return book


def write_json(path, data):
    """Write JSON the way the in-game editor does: 2-space indent, UTF-8."""
    text = json.dumps(data, indent=2, ensure_ascii=False) + "\n"
    Path(path).write_text(text, encoding="utf-8")
