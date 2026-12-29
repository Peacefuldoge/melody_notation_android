"""Pure three-way planning over inspected project bundle manifests.

The caller selects a verified common ancestor and validates references again on
the assembled tree. A plan by itself never authorizes a filesystem change.
"""
from __future__ import annotations

import unicodedata

from .project_bundle import MANIFEST, _portable


# An explicit empty directory, an absent entry and a file must stay distinct.
_Tree = dict[str, tuple[str, int] | None]
_MISSING = object()


def _tree(report: dict) -> _Tree:
    """Include implicit parents so deleting a directory competes with additions below it."""
    directories = report.get("directories", [])
    if not isinstance(directories, list) or not isinstance(report.get("files"), list):
        raise ValueError("同步清单缺少文件或目录列表")
    tree = {}
    for name in directories:
        _portable(name)
        if name in tree:
            raise ValueError(f"同步清单目录重复 {name}")
        tree[name] = None
    for item in report["files"]:
        name, digest, size = item["path"], item["sha256"], item["size"]
        _portable(name)
        if name in tree:
            raise ValueError(f"同步清单路径重复 {name}")
        if not isinstance(digest, str) or not digest or not isinstance(size, int) or size < 0:
            raise ValueError(f"同步清单文件信息无效 {name}")
        tree[name] = (digest, size)
    for name in list(tree):
        parent = name.rpartition("/")[0]
        while parent:
            if tree.setdefault(parent, None) is not None:
                raise ValueError(f"同步清单文件与目录重名 {parent}")
            parent = parent.rpartition("/")[0]
    return tree


def _collisions(tree: _Tree) -> set[str]:
    """Check portability after merging two independently valid trees."""
    seen, conflicts = {}, set()
    for path in tree:
        key = unicodedata.normalize("NFC", path).casefold()
        previous = seen.setdefault(key, path)
        if previous != path:
            conflicts.update((previous, path))
        parent = path.rpartition("/")[0]
        if parent and tree.get(parent, _MISSING) is not None:
            conflicts.add(parent)
    return conflicts


def _ambiguous_moves(base: _Tree, local: _Tree, incoming: _Tree) -> set[str]:
    """A shared deletion can hide a rename on one branch and deletion on the other."""
    def leaves(tree):
        # Non-empty folders are represented by their children. Empty folders
        # have no content signature, so a pair of new names needs review.
        return tree.keys() - {p.rpartition("/")[0] for p in tree}

    def targets(tree):
        exact, possible = {}, {}
        for name in leaves(tree) - base.keys():
            signature = tree[name]
            exact.setdefault(signature, set()).add(name)
            if signature is not None:
                suffix = name.rpartition(".")[2].casefold()
                possible.setdefault(suffix, set()).add(name)
        return exact, possible

    left, left_types = targets(local)
    right, right_types = targets(incoming)
    ambiguous = set()
    for name in leaves(base) - local.keys() - incoming.keys():
        signature = base[name]
        # Prefer equal bytes. If the moved file was also edited, the format
        # alone cannot tell a move from an unrelated new file.
        if signature is None or signature in left or signature in right:
            differs = left.get(signature) != right.get(signature)
        else:
            suffix = name.rpartition(".")[2].casefold()
            differs = left_types.get(suffix) != right_types.get(suffix)
        if differs:
            ambiguous.add(name)
    return ambiguous


def _changes(local: _Tree, target: _Tree) -> dict:
    before = {p for p, v in local.items() if v is not None}
    after = {p for p, v in target.items() if v is not None}
    old_dirs, new_dirs = local.keys() - before, target.keys() - after
    return {
        "added": sorted(after - before),
        "changed": sorted(p for p in before & after if local[p] != target[p]),
        "deleted": sorted(before - after),
        "directory_added": sorted(new_dirs - old_dirs),
        "directory_deleted": sorted(old_dirs - new_dirs),
    }


def plan_sync(base: dict | None, local: dict, incoming: dict) -> dict:
    """Compare three snapshots by project, revision and content, never by file time.

    The delta is relative to local. A conflict shows the incoming differences
    for review but omits all sources, preventing a partial merge. Divergent
    heads need a two-parent revision even when they reached identical content.
    """
    left, right = _tree(local), _tree(incoming)
    original = _tree(base) if base is not None else {}

    def conflict(reason, paths=()):
        return {
            "status": "conflict", "reason": reason,
            "conflicts": sorted(set(paths) or {MANIFEST}),
            "sources": {}, "directories": [], "parents": [], "revision_id": "",
            **_changes(left, right),
        }

    reports = [(local, left), (incoming, right)]
    if base is not None:
        reports.append((base, original))
    seen = {}
    for report, tree in reports:
        if report.get("status", "ready") != "ready":
            return conflict("工程包无法安全写入，请保留原包")
        if not report.get("project_id") or report["project_id"] != local["project_id"]:
            return conflict("工程标识不同，请分别保留")
        revision = report.get("revision_id")
        parents = report.get("parents", [])
        if not revision or revision in parents:
            return conflict("修订标识或父修订无效")
        if seen.setdefault(revision, (tree, parents)) != (tree, parents):
            return conflict("同一修订对应不同内容或父修订，请保留两个版本")

    local_id, remote_id = local["revision_id"], incoming["revision_id"]
    if local_id == remote_id:
        status, head, target = "unchanged", local, left
    elif base is None:
        differences = {p for p in left.keys() | right.keys() if left.get(p, _MISSING) != right.get(p, _MISSING)}
        return conflict("未找到共同版本，请分别保留完整工程", differences)
    elif base["revision_id"] == local_id:
        status, head, target = "incoming", incoming, right
    elif base["revision_id"] == remote_id:
        status, head, target = "local", local, left
    else:
        status, head, target = "merge", None, {}
        conflicts = _ambiguous_moves(original, left, right)
        for name in original.keys() | left.keys() | right.keys():
            old = original.get(name, _MISSING)
            ours, theirs = left.get(name, _MISSING), right.get(name, _MISSING)
            if ours == theirs or theirs == old:
                value = ours
            elif ours == old:
                value = theirs
            else:
                conflicts.add(name)
                continue
            if value is not _MISSING:
                target[name] = value
        if conflicts:
            return conflict("双方修改、删除或改名发生冲突，请保留两个版本", conflicts)

    collisions = _collisions(target)
    if collisions:
        return conflict("路径重名或目录删除与新增冲突，请检查双方工程", collisions)
    return {
        "status": status, "reason": "", "conflicts": [],
        "sources": {p: "local" if left.get(p) == target[p] else "incoming"
                    for p in sorted(target) if target[p] is not None},
        "directories": sorted(p for p, v in target.items() if v is None),
        "parents": list(head.get("parents", [])) if head is not None else [local_id, remote_id],
        "revision_id": head["revision_id"] if head is not None else "",
        **_changes(left, target),
    }
