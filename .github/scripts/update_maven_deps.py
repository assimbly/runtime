#!/usr/bin/env python3
"""
Analyze and apply Maven root pom.xml property version updates based on
versions-maven-plugin display-dependency-updates output.

Subcommands:
  analyze  Parse Pass 1 (minor/patch) and Pass 2 (all/major) plugin logs,
           map updates back to root pom.xml <properties>, apply ignore rules,
           and output structured JSON (plus rendered Markdown bodies).
  apply    Surgically update one or more <properties> in root pom.xml without
           reformatting or touching module POMs.
"""

from __future__ import annotations

import argparse
import fnmatch
import json
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path
from typing import Any

ALWAYS_IGNORED_PROPERTIES = {
    "assimbly.version",
    "maven.compiler.source",
    "maven.compiler.target",
    "maven.versions.rules",
    "project.build.sourceEncoding",
    "main.basedir",
}

ALWAYS_IGNORED_COORDS = [
    "org.assimbly:*",
]

PRERELEASE_RE = re.compile(
    r"(?i)(?:^|[._-])(alpha|beta|rc|cr|milestone|preview|snapshot|ea|m\d+|b\d+)(?:[._\d-]|$)"
)
CALVER_8_RE = re.compile(r"^\d{8}$")
GOOGLE_API_RE = re.compile(r"^v(\d+)-rev(\d+)-(\d+)(?:\.(\d+))?(?:\.(\d+))?$")
LEADING_NUMERIC_RE = re.compile(r"^v?(\d+(?:\.\d+)*)")
JRE_SUFFIX_RE = re.compile(r"(?i)\.jre(\d+)$")

# Matches single-line: "group:artifact .... 1.0.0 -> 1.0.1"
SINGLE_LINE_UPDATE_RE = re.compile(
    r"^\s*([A-Za-z0-9_.-]+:[A-Za-z0-9_.-]+)\s+\.{2,}\s+(\S+)\s+->\s+(\S+)\s*$"
)
# Matches wrapped line 1: "group:artifact ...." (no version on this line)
WRAPPED_COORD_RE = re.compile(
    r"^\s*([A-Za-z0-9_.-]+:[A-Za-z0-9_.-]+)\s+\.{2,}\s*$"
)
# Matches wrapped line 2: "   1.0.0 -> 1.0.1"
WRAPPED_VERSION_RE = re.compile(r"^\s*(\S+)\s+->\s+(\S+)\s*$")
PROP_REF_RE = re.compile(r"^\$\{([^}]+)\}$")


def strip_ns(tag: str) -> str:
    if "}" in tag:
        return tag.split("}", 1)[1]
    return tag


def find_child(elem: ET.Element, name: str) -> ET.Element | None:
    for child in elem:
        if strip_ns(child.tag) == name:
            return child
    return None


def find_children(elem: ET.Element, name: str) -> list[ET.Element]:
    return [child for child in elem if strip_ns(child.tag) == name]


def child_text(elem: ET.Element, name: str) -> str | None:
    child = find_child(elem, name)
    if child is not None and child.text is not None:
        return child.text.strip()
    return None


def load_ignore_list(ignore_file: Path | None) -> list[str]:
    if ignore_file is None or not ignore_file.exists():
        return []
    entries: list[str] = []
    for raw_line in ignore_file.read_text(encoding="utf-8").splitlines():
        line = raw_line.split("#", 1)[0].strip()
        if not line or line == "ignore:" or line == "ignore: []":
            continue
        if line.startswith("- "):
            item = line[2:].strip().strip("'\"")
            if item:
                entries.append(item)
    return entries


def is_prerelease(version: str) -> bool:
    return bool(PRERELEASE_RE.search(version))


def parse_numeric_tuple(version: str) -> list[int] | None:
    m = LEADING_NUMERIC_RE.match(version.strip())
    if not m:
        return None
    return [int(part) for part in m.group(1).split(".")]


def compare_versions_key(version: str) -> tuple[int, tuple[int, ...], str]:
    """Sortable key for choosing between multiple candidate versions."""
    if CALVER_8_RE.match(version):
        return (1, (int(version),), version)
    gm = GOOGLE_API_RE.match(version)
    if gm:
        nums = tuple(int(x) for x in gm.groups() if x is not None)
        return (2, nums, version)
    nums_list = parse_numeric_tuple(version)
    if nums_list is not None:
        return (3, tuple(nums_list), version)
    return (0, (), version)


def classify_update(current: str, candidate: str) -> str:
    """
    Classify version transition as 'major', 'minor', 'patch', or 'skip'.
    """
    cur = current.strip()
    cand = candidate.strip()
    if not cur or not cand or cur == cand:
        return "skip"
    if is_prerelease(cand):
        return "skip"

    # Guard against JRE classifier downgrade (e.g., 13.6.3.jre11 -> 13.6.4.jre8)
    cur_jre = JRE_SUFFIX_RE.search(cur)
    cand_jre = JRE_SUFFIX_RE.search(cand)
    if cur_jre and cand_jre and int(cand_jre.group(1)) < int(cur_jre.group(1)):
        return "skip"

    # CalVer 8-digit integer (e.g., org.json:json 20260814 -> 20261213)
    if CALVER_8_RE.match(cur) and CALVER_8_RE.match(cand):
        return "minor" if int(cand) > int(cur) else "skip"

    # Google API revision format (e.g., v3-rev20261106-2.9.2)
    cur_g = GOOGLE_API_RE.match(cur)
    cand_g = GOOGLE_API_RE.match(cand)
    if cur_g and cand_g:
        cur_api, cur_rev = int(cur_g.group(1)), int(cur_g.group(2))
        cand_api, cand_rev = int(cand_g.group(1)), int(cand_g.group(2))
        if cand_api < cur_api:
            return "skip"
        if cand_api > cur_api:
            return "major"
        cur_client_major = int(cur_g.group(3))
        cand_client_major = int(cand_g.group(3))
        if cand_client_major > cur_client_major:
            return "major"
        if cand_rev > cur_rev or compare_versions_key(cand) > compare_versions_key(cur):
            return "minor"
        return "skip"

    cur_nums = parse_numeric_tuple(cur)
    cand_nums = parse_numeric_tuple(cand)
    if not cur_nums or not cand_nums:
        return "skip"

    max_len = max(len(cur_nums), len(cand_nums), 3)
    cur_pad = cur_nums + [0] * (max_len - len(cur_nums))
    cand_pad = cand_nums + [0] * (max_len - len(cand_nums))

    if cand_pad[0] < cur_pad[0]:
        return "skip"
    if cand_pad[0] > cur_pad[0]:
        return "major"

    if cand_pad[1] < cur_pad[1]:
        return "skip"
    if cand_pad[1] > cur_pad[1]:
        return "minor"

    for c_seg, n_seg in zip(cur_pad[2:], cand_pad[2:]):
        if n_seg < c_seg:
            return "skip"
        if n_seg > c_seg:
            return "patch"

    # Same numeric segments: e.g., graduating from 1.19.0-beta29 to 1.19.0
    if is_prerelease(cur) and not is_prerelease(cand):
        return "patch"

    return "skip"


def parse_pom_property_map(root_pom: Path) -> tuple[dict[str, str], dict[str, set[str]], dict[str, set[str]]]:
    """
    Returns:
      properties: property_name -> current_value (from root pom.xml)
      coord_to_props: "groupId:artifactId" -> set(property_name)
      prop_to_coords: property_name -> set("groupId:artifactId")
    """
    root_tree = ET.parse(root_pom)
    root = root_tree.getroot()

    properties: dict[str, str] = {}
    props_elem = find_child(root, "properties")
    if props_elem is not None:
        for child in props_elem:
            if isinstance(child.tag, str) and child.text is not None:
                properties[strip_ns(child.tag)] = child.text.strip()

    pom_files = [root_pom]
    modules_elem = find_child(root, "modules")
    if modules_elem is not None:
        for mod in find_children(modules_elem, "module"):
            if mod.text and mod.text.strip():
                mod_pom = root_pom.parent / mod.text.strip() / "pom.xml"
                if mod_pom.exists():
                    pom_files.append(mod_pom)

    coord_to_props: dict[str, set[str]] = {}
    prop_to_coords: dict[str, set[str]] = {}

    for pom_file in pom_files:
        tree = ET.parse(pom_file)
        proj = tree.getroot()
        containers: list[ET.Element] = []

        deps = find_child(proj, "dependencies")
        if deps is not None:
            containers.append(deps)

        dep_mgmt = find_child(proj, "dependencyManagement")
        if dep_mgmt is not None:
            mgmt_deps = find_child(dep_mgmt, "dependencies")
            if mgmt_deps is not None:
                containers.append(mgmt_deps)

        for container in containers:
            for dep in find_children(container, "dependency"):
                gid = child_text(dep, "groupId")
                aid = child_text(dep, "artifactId")
                ver = child_text(dep, "version")
                if not gid or not aid or not ver:
                    continue
                m = PROP_REF_RE.match(ver)
                if not m:
                    continue
                prop_name = m.group(1)
                if prop_name not in properties:
                    continue
                coord = f"{gid}:{aid}"
                coord_to_props.setdefault(coord, set()).add(prop_name)
                prop_to_coords.setdefault(prop_name, set()).add(coord)

    return properties, coord_to_props, prop_to_coords


def parse_versions_plugin_output(log_path: Path) -> dict[str, tuple[str, str]]:
    """
    Parse versions:display-dependency-updates output (either stdout log or
    -Dversions.outputFile). Handles single-line and wrapped two-line entries.
    Returns: coord -> (current_version, target_version)
    """
    if not log_path.exists():
        return {}

    updates: dict[str, tuple[str, str]] = {}
    pending_coord: str | None = None

    for raw_line in log_path.read_text(encoding="utf-8", errors="replace").splitlines():
        line = re.sub(r"^\[(?:INFO|WARNING|WARN)\]\s*", "", raw_line)

        if pending_coord is not None:
            m_ver = WRAPPED_VERSION_RE.match(line)
            if m_ver:
                cur_v, new_v = m_ver.group(1), m_ver.group(2)
                updates[pending_coord] = (cur_v, new_v)
                pending_coord = None
                continue
            pending_coord = None

        m_single = SINGLE_LINE_UPDATE_RE.match(line)
        if m_single:
            coord, cur_v, new_v = m_single.group(1), m_single.group(2), m_single.group(3)
            updates[coord] = (cur_v, new_v)
            continue

        m_wrap = WRAPPED_COORD_RE.match(line)
        if m_wrap:
            pending_coord = m_wrap.group(1)

    return updates


def find_ignore_match(
    prop_name: str, coords: set[str], ignore_entries: list[str]
) -> str | None:
    if prop_name in ALWAYS_IGNORED_PROPERTIES:
        return f"built-in:{prop_name}"

    for coord in coords:
        for pattern in ALWAYS_IGNORED_COORDS:
            if fnmatch.fnmatch(coord, pattern):
                return f"built-in:{pattern}"

    for rule in ignore_entries:
        if rule == prop_name or fnmatch.fnmatch(prop_name, rule):
            return rule
        for coord in coords:
            if rule == coord or fnmatch.fnmatch(coord, rule):
                return rule
    return None


def sanitize_branch_segment(name: str) -> str:
    return re.sub(r"[^A-Za-z0-9._-]", "-", name)


def build_minor_patch_pr_body(
    updates: list[dict[str, Any]], ignored: list[dict[str, Any]], target_branch: str
) -> str:
    lines = [
        f"Automated weekly patch and minor dependency updates targeting `{target_branch}`.",
        "",
        "| Property | Artifacts | Current | New | Type |",
        "| --- | --- | --- | --- | --- |",
    ]
    for item in updates:
        arts = ", ".join(f"`{a}`" for a in item["artifacts"])
        lines.append(
            f"| `{item['property']}` | {arts} | `{item['current']}` | `{item['target']}` | {item['update_type']} |"
        )
    if ignored:
        lines.extend(
            [
                "",
                "<details>",
                f"<summary>Ignored updates ({len(ignored)})</summary>",
                "",
                "| Property | Current | Available | Ignored By |",
                "| --- | --- | --- | --- |",
            ]
        )
        for item in ignored:
            lines.append(
                f"| `{item['property']}` | `{item['current']}` | `{item['target']}` | `{item['matched_rule']}` |"
            )
        lines.extend(["", "</details>"])
    lines.extend(
        [
            "",
            "This PR is verified with `mvn --batch-mode clean test` and merged automatically when green.",
            "To pin a dependency, add its property name or `groupId:artifactId` to `.github/dependency-updates-ignore.yml`.",
        ]
    )
    return "\n".join(lines)


def build_major_pr_body(item: dict[str, Any], target_branch: str) -> str:
    arts = "\n".join(f"- `{a}`" for a in item["artifacts"])
    return "\n".join(
        [
            f"Major dependency upgrade detected during the weekly Monday check targeting `{target_branch}`.",
            "",
            "| Property | Current | New |",
            "| --- | --- | --- |",
            f"| `{item['property']}` | `{item['current']}` | `{item['target']}` |",
            "",
            "**Affected artifact(s):**",
            arts,
            "",
            "Major upgrades are **never auto-merged**. Please review release notes, verify CI test results on this PR, and merge when ready.",
            "",
            f"> To temporarily ignore this dependency, add `- {item['property']}` to `.github/dependency-updates-ignore.yml`.",
        ]
    )


def build_summary_markdown(
    minor_patch: list[dict[str, Any]],
    major: list[dict[str, Any]],
    ignored: list[dict[str, Any]],
    unmapped: list[dict[str, Any]],
    target_branch: str,
    dry_run: bool,
) -> str:
    mode = " (DRY RUN)" if dry_run else ""
    lines = [f"## Dependency Update Analysis (`{target_branch}`){mode}", ""]

    lines.append(f"### Patch & Minor Updates ({len(minor_patch)})")
    if minor_patch:
        lines.extend(
            [
                "| Property | Current | New | Type | Artifacts |",
                "| --- | --- | --- | --- | --- |",
            ]
        )
        for item in minor_patch:
            arts = ", ".join(f"`{a}`" for a in item["artifacts"])
            lines.append(
                f"| `{item['property']}` | `{item['current']}` | `{item['target']}` | {item['update_type']} | {arts} |"
            )
    else:
        lines.append("_No patch or minor updates available._")

    lines.extend(["", f"### Major Updates ({len(major)})"])
    if major:
        lines.extend(
            [
                "| Property | Current | New | Artifacts |",
                "| --- | --- | --- | --- |",
            ]
        )
        for item in major:
            arts = ", ".join(f"`{a}`" for a in item["artifacts"])
            lines.append(
                f"| `{item['property']}` | `{item['current']}` | `{item['target']}` | {arts} |"
            )
    else:
        lines.append("_No major updates available._")

    if ignored:
        lines.extend(["", f"### Ignored ({len(ignored)})"])
        lines.extend(
            [
                "| Property | Current | Available | Rule |",
                "| --- | --- | --- | --- |",
            ]
        )
        for item in ignored:
            lines.append(
                f"| `{item['property']}` | `{item['current']}` | `{item['target']}` | `{item['matched_rule']}` |"
            )

    if unmapped:
        lines.extend(
            [
                "",
                "<details>",
                f"<summary>Skipped unmapped / BOM-managed dependencies ({len(unmapped)})</summary>",
                "",
                "| Coordinate | Current | Available |",
                "| --- | --- | --- |",
            ]
        )
        for item in unmapped:
            lines.append(
                f"| `{item['coordinate']}` | `{item['current']}` | `{item['target']}` |"
            )
        lines.extend(["", "</details>"])

    return "\n".join(lines)


def aggregate_property_updates(
    raw_updates: dict[str, tuple[str, str]],
    properties: dict[str, str],
    coord_to_props: dict[str, set[str]],
    prop_to_coords: dict[str, set[str]],
    ignore_entries: list[str],
    allowed_types: set[str],
) -> tuple[list[dict[str, Any]], dict[str, dict[str, Any]], list[dict[str, Any]]]:
    """
    Aggregate raw coordinate updates by root pom.xml property.
    Returns (selected_updates, ignored_by_prop, unmapped_list).
    """
    per_prop_candidates: dict[str, list[tuple[str, str, str]]] = {}
    unmapped: list[dict[str, Any]] = []

    for coord, (cur_v, cand_v) in sorted(raw_updates.items()):
        props = coord_to_props.get(coord)
        if not props:
            # Skip internal Assimbly artifacts from unmapped noise
            if any(fnmatch.fnmatch(coord, pat) for pat in ALWAYS_IGNORED_COORDS):
                continue
            unmapped.append({"coordinate": coord, "current": cur_v, "target": cand_v})
            continue
        for prop_name in sorted(props):
            per_prop_candidates.setdefault(prop_name, []).append((coord, cur_v, cand_v))

    selected: list[dict[str, Any]] = []
    ignored: dict[str, dict[str, Any]] = {}

    for prop_name in sorted(per_prop_candidates.keys()):
        current_prop_val = properties[prop_name]
        all_coords = prop_to_coords.get(prop_name, set())
        entries = per_prop_candidates[prop_name]

        # Classify every reported candidate against the actual root property value
        valid_candidates: list[tuple[str, str]] = []
        for _coord, _cur_v, cand_v in entries:
            kind = classify_update(current_prop_val, cand_v)
            if kind in allowed_types:
                valid_candidates.append((cand_v, kind))

        if not valid_candidates:
            continue

        # Choose conservative minimum among valid candidates for shared properties
        best_target, best_kind = min(
            valid_candidates, key=lambda pair: compare_versions_key(pair[0])
        )

        matched_rule = find_ignore_match(prop_name, all_coords, ignore_entries)
        if matched_rule is not None:
            ignored[prop_name] = {
                "property": prop_name,
                "current": current_prop_val,
                "target": best_target,
                "matched_rule": matched_rule,
                "artifacts": sorted(all_coords),
            }
            continue

        selected.append(
            {
                "property": prop_name,
                "current": current_prop_val,
                "target": best_target,
                "update_type": best_kind,
                "artifacts": sorted(all_coords),
            }
        )

    return selected, ignored, unmapped


def cmd_analyze(args: argparse.Namespace) -> int:
    root_pom = Path(args.pom)
    ignore_entries = load_ignore_list(Path(args.ignore) if args.ignore else None)
    properties, coord_to_props, prop_to_coords = parse_pom_property_map(root_pom)

    minor_raw = parse_versions_plugin_output(Path(args.minor_log)) if args.minor_log else {}
    all_raw = parse_versions_plugin_output(Path(args.all_log)) if args.all_log else {}

    minor_patch, ignored_minor, unmapped_minor = aggregate_property_updates(
        minor_raw,
        properties,
        coord_to_props,
        prop_to_coords,
        ignore_entries,
        allowed_types={"minor", "patch"},
    )
    major, ignored_major, unmapped_all = aggregate_property_updates(
        all_raw,
        properties,
        coord_to_props,
        prop_to_coords,
        ignore_entries,
        allowed_types={"major"},
    )

    ignored_merged = {**ignored_minor, **ignored_major}
    ignored_list = [ignored_merged[k] for k in sorted(ignored_merged.keys())]

    unmapped_seen: dict[str, dict[str, Any]] = {}
    for item in unmapped_minor + unmapped_all:
        unmapped_seen[item["coordinate"]] = item
    unmapped_list = [unmapped_seen[k] for k in sorted(unmapped_seen.keys())]

    branch_slug = sanitize_branch_segment(args.target_branch)
    for item in major:
        prop_slug = sanitize_branch_segment(item["property"])
        item["pr_branch"] = f"deps/major/{branch_slug}/{prop_slug}"
        item["pr_title"] = (
            f"chore(deps): major update {item['property']} from {item['current']} to {item['target']}"
        )
        item["pr_body"] = build_major_pr_body(item, args.target_branch)

    result = {
        "target_branch": args.target_branch,
        "minor_patch": minor_patch,
        "major": major,
        "ignored": ignored_list,
        "unmapped": unmapped_list,
        "minor_patch_pr_branch": f"deps/minor-patch-{branch_slug}",
        "minor_patch_pr_title": f"chore(deps): update patch and minor dependencies ({args.target_branch})",
        "minor_patch_pr_body": build_minor_patch_pr_body(
            minor_patch, ignored_list, args.target_branch
        ),
        "summary_markdown": build_summary_markdown(
            minor_patch,
            major,
            ignored_list,
            unmapped_list,
            args.target_branch,
            args.dry_run,
        ),
    }

    output_text = json.dumps(result, indent=2)
    if args.output:
        out_path = Path(args.output)
        out_path.parent.mkdir(parents=True, exist_ok=True)
        out_path.write_text(output_text + "\n", encoding="utf-8")
    else:
        print(output_text)
    return 0


def apply_pom_updates(root_pom: Path, updates: dict[str, str]) -> list[str]:
    """
    Surgically update <properties> values in root pom.xml while preserving
    exact XML formatting, comments, and line endings.
    """
    raw_bytes = root_pom.read_bytes()
    content = raw_bytes.decode("utf-8")

    # Restrict edits strictly to the <properties>...</properties> block
    props_match = re.search(r"(<properties\b[^>]*>)(.*?)(</properties>)", content, re.DOTALL)
    if not props_match:
        raise ValueError(f"No <properties> block found in {root_pom}")

    props_open, props_body, props_close = (
        props_match.group(1),
        props_match.group(2),
        props_match.group(3),
    )

    changed: list[str] = []
    new_body = props_body
    for prop_name, new_val in updates.items():
        tag_re = re.compile(
            rf"(<{re.escape(prop_name)}>)([^<]*)(</{re.escape(prop_name)}>)"
        )
        m = tag_re.search(new_body)
        if not m:
            raise ValueError(f"Property <{prop_name}> not found in {root_pom}")
        old_val = m.group(2).strip()
        if old_val != new_val:
            new_body = tag_re.sub(rf"\g<1>{new_val}\g<3>", new_body, count=1)
            changed.append(f"{prop_name}: {old_val} -> {new_val}")

    if changed:
        new_content = (
            content[: props_match.start()]
            + props_open
            + new_body
            + props_close
            + content[props_match.end() :]
        )
        root_pom.write_bytes(new_content.encode("utf-8"))

    return changed


def cmd_apply(args: argparse.Namespace) -> int:
    root_pom = Path(args.pom)
    updates: dict[str, str] = {}

    if args.from_json:
        data = json.loads(Path(args.from_json).read_text(encoding="utf-8"))
        section = data.get(args.section, [])
        for item in section:
            updates[item["property"]] = item["target"]

    for kv in args.set_prop or []:
        if "=" not in kv:
            raise ValueError(f"Invalid --set argument (expected prop=version): {kv}")
        k, v = kv.split("=", 1)
        updates[k.strip()] = v.strip()

    changed = apply_pom_updates(root_pom, updates)
    for line in changed:
        print(line)
    return 0


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Maven root pom.xml dependency updater")
    sub = parser.add_subparsers(dest="command", required=True)

    p_analyze = sub.add_parser("analyze", help="Analyze versions-maven-plugin output")
    p_analyze.add_argument("--pom", default="pom.xml", help="Path to root pom.xml")
    p_analyze.add_argument("--minor-log", help="Path to Pass 1 (allowMajorUpdates=false) log")
    p_analyze.add_argument("--all-log", help="Path to Pass 2 (allowMajorUpdates=true) log")
    p_analyze.add_argument("--ignore", default=".github/dependency-updates-ignore.yml")
    p_analyze.add_argument("--target-branch", default="next-app")
    p_analyze.add_argument("--dry-run", action="store_true")
    p_analyze.add_argument("--output", help="Write JSON output to file")
    p_analyze.set_defaults(func=cmd_analyze)

    p_apply = sub.add_parser("apply", help="Apply property updates to root pom.xml")
    p_apply.add_argument("--pom", default="pom.xml", help="Path to root pom.xml")
    p_apply.add_argument("--from-json", help="Analysis JSON file")
    p_apply.add_argument("--section", default="minor_patch", choices=["minor_patch", "major"])
    p_apply.add_argument("--set", dest="set_prop", action="append", help="Set property=version")
    p_apply.set_defaults(func=cmd_apply)

    args = parser.parse_args(argv)
    return args.func(args)


if __name__ == "__main__":
    sys.exit(main())
