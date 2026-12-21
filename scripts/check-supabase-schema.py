#!/usr/bin/env python3
"""Static consistency check: Edge Function tables vs Supabase migrations.

بررسی ایستا: جدول‌های استفاده‌شده در Edge Function در برابر migrationها.

Parses:
  * supabase/functions/agro-api/index.ts  — every `.from("table")` call and
    every upsert `onConflict: "a,b,c"` target (with its table).
  * supabase/migrations/*.sql             — `create table` definitions with
    their PRIMARY KEY / UNIQUE constraints, `enable row level security`
    statements, and `create policy ... to <role>` statements.

Fails (exit 1) when:
  * a table used by the function has no `create table` in the migrations,
  * a created table does not have RLS enabled,
  * a created table has no policy at all (fail-closed would make it
    unreachable for the user client the function relies on),
  * any policy is granted `to anon` or `to public` (permissive anon access
    is forbidden by design),
  * an upsert onConflict target is not backed by a PRIMARY KEY / UNIQUE
    constraint on exactly those columns (PostgREST upsert would fail).

This is a STATIC check only. It does not connect to Supabase/Postgres and
does not prove the SQL applies cleanly — the schema is unproven on a real
Supabase project until the migrations are run there (see supabase/README.md).
این بررسی فقط ایستا است و روی پروژه واقعی سوپابیس اثبات نشده است.

Usage:  python3 scripts/check-supabase-schema.py [repo-root]
Exit:   0 = consistent, 1 = mismatch, 2 = input files missing.
"""

from __future__ import annotations

import re
import sys
from pathlib import Path


def strip_sql_comments(sql: str) -> str:
    """Remove -- line comments (our migrations have no -- inside literals
    except Persian labels, which contain no double hyphens)."""
    return re.sub(r"--[^\n]*", "", sql)


def parse_function_tables(ts: str) -> tuple[set[str], list[tuple[str, tuple[str, ...]]]]:
    """Return (tables used via .from("..."), [(table, onConflict cols)])."""
    tables = set(re.findall(r'\.from\(\s*"([a-zA-Z0-9_]+)"\s*\)', ts))
    conflicts: list[tuple[str, tuple[str, ...]]] = []
    # For each onConflict, the owning table is the nearest preceding .from().
    from_calls = [
        (m.start(), m.group(1))
        for m in re.finditer(r'\.from\(\s*"([a-zA-Z0-9_]+)"\s*\)', ts)
    ]
    for m in re.finditer(r'onConflict:\s*"([a-zA-Z0-9_,\s]+)"', ts):
        cols = tuple(c.strip() for c in m.group(1).split(",") if c.strip())
        preceding = [t for pos, t in from_calls if pos < m.start()]
        table = preceding[-1] if preceding else "<unknown>"
        conflicts.append((table, cols))
    return tables, conflicts


def split_top_level(body: str) -> list[str]:
    """Split a CREATE TABLE body on commas not nested in parentheses."""
    parts, depth, current = [], 0, []
    for ch in body:
        if ch == "(":
            depth += 1
        elif ch == ")":
            depth -= 1
        if ch == "," and depth == 0:
            parts.append("".join(current))
            current = []
        else:
            current.append(ch)
    if current:
        parts.append("".join(current))
    return [p.strip() for p in parts if p.strip()]


def parse_migrations(sql: str) -> dict:
    """Extract created tables (+unique column sets), RLS tables, policies."""
    sql = strip_sql_comments(sql)

    tables: dict[str, set[frozenset[str]]] = {}
    for m in re.finditer(
        r"create\s+table\s+(?:if\s+not\s+exists\s+)?(?:public\.)?(\w+)\s*\(",
        sql,
        re.IGNORECASE,
    ):
        name = m.group(1)
        # Walk to the matching close paren of the column list.
        start = m.end() - 1
        depth = 0
        end = None
        for i in range(start, len(sql)):
            if sql[i] == "(":
                depth += 1
            elif sql[i] == ")":
                depth -= 1
                if depth == 0:
                    end = i
                    break
        if end is None:
            continue
        uniques: set[frozenset[str]] = tables.setdefault(name, set())
        for item in split_top_level(sql[start + 1 : end]):
            low = item.lower()
            cols_match = re.search(
                r"(?:primary\s+key|unique)\s*\(([^)]+)\)", low
            )
            if cols_match and (
                low.startswith("constraint")
                or low.startswith("primary key")
                or low.startswith("unique")
            ):
                cols = frozenset(
                    c.strip().strip('"') for c in cols_match.group(1).split(",")
                )
                uniques.add(cols)
            elif re.search(r"\b(primary\s+key|unique)\b", low):
                # Column-level: first token is the column name.
                col = item.split()[0].strip('"').lower()
                uniques.add(frozenset({col}))

    rls_tables = set(
        re.findall(
            r"alter\s+table\s+(?:public\.)?(\w+)\s+enable\s+row\s+level\s+security",
            sql,
            re.IGNORECASE,
        )
    )

    policies: list[tuple[str, str, str]] = []  # (policy, table, roles)
    for m in re.finditer(
        r"create\s+policy\s+(\w+)\s+on\s+(?:public\.)?(\w+)(.*?);",
        sql,
        re.IGNORECASE | re.DOTALL,
    ):
        role_match = re.search(r"\bto\s+([a-zA-Z0-9_,\s]+?)(?:\busing\b|\bwith\b|$)",
                               m.group(3), re.IGNORECASE)
        roles = role_match.group(1).strip().lower() if role_match else ""
        policies.append((m.group(1), m.group(2), roles))

    return {"tables": tables, "rls": rls_tables, "policies": policies}


def main() -> int:
    repo = Path(sys.argv[1]).resolve() if len(sys.argv) > 1 else Path(__file__).resolve().parent.parent
    fn_path = repo / "supabase" / "functions" / "agro-api" / "index.ts"
    mig_dir = repo / "supabase" / "migrations"

    if not fn_path.is_file():
        print(f"ERROR: Edge Function not found: {fn_path}")
        return 2
    migration_files = sorted(mig_dir.glob("*.sql")) if mig_dir.is_dir() else []
    if not migration_files:
        print(f"ERROR: no migrations found in {mig_dir}")
        return 2

    ts = fn_path.read_text(encoding="utf-8")
    sql = "\n".join(p.read_text(encoding="utf-8") for p in migration_files)

    fn_tables, conflicts = parse_function_tables(ts)
    parsed = parse_migrations(sql)
    mig_tables: dict[str, set[frozenset[str]]] = parsed["tables"]
    rls_tables: set[str] = parsed["rls"]
    policies: list[tuple[str, str, str]] = parsed["policies"]
    policy_tables = {table for _, table, _ in policies}

    errors: list[str] = []
    warnings: list[str] = []

    for table in sorted(fn_tables):
        if table not in mig_tables:
            errors.append(f"table '{table}' used by Edge Function (.from) "
                          f"has no CREATE TABLE in migrations")

    for table in sorted(mig_tables):
        if table not in rls_tables:
            errors.append(f"table '{table}' created but RLS is not enabled")
        if table not in policy_tables:
            errors.append(f"table '{table}' has no RLS policy "
                          f"(user client would be locked out)")
        if table not in fn_tables:
            warnings.append(f"table '{table}' created but never used via "
                            f".from() in the Edge Function")

    for policy, table, roles in policies:
        role_set = {r.strip() for r in roles.split(",") if r.strip()}
        if role_set & {"anon", "public"}:
            errors.append(f"policy '{policy}' on '{table}' is granted to "
                          f"{sorted(role_set & {'anon', 'public'})} — "
                          f"permissive anon access is forbidden")
        if not role_set:
            errors.append(f"policy '{policy}' on '{table}' has no TO role "
                          f"(defaults to public) — forbidden")

    for table, cols in conflicts:
        uniques = mig_tables.get(table, set())
        if frozenset(cols) not in uniques:
            errors.append(
                f"upsert onConflict '{','.join(cols)}' on '{table}' is not "
                f"backed by a PRIMARY KEY / UNIQUE constraint on exactly "
                f"those columns (found: "
                f"{sorted(','.join(sorted(u)) for u in uniques) or 'none'})"
            )

    print("Supabase schema static check (NOT proven on a real project)")
    print(f"  migrations : {', '.join(p.name for p in migration_files)}")
    print(f"  function tables ({len(fn_tables)}): {', '.join(sorted(fn_tables))}")
    print(f"  migration tables ({len(mig_tables)}): {', '.join(sorted(mig_tables))}")
    print(f"  RLS enabled on {len(rls_tables)} table(s); "
          f"{len(policies)} polic(ies) defined")
    for table, cols in conflicts:
        print(f"  upsert conflict target: {table} ({', '.join(cols)})")

    for warning in warnings:
        print(f"WARNING: {warning}")
    if errors:
        for error in errors:
            print(f"FAIL: {error}")
        print(f"RESULT: FAIL ({len(errors)} error(s))")
        return 1
    print("RESULT: OK — every .from() table exists, RLS enabled everywhere, "
          "no anon/public policies, all onConflict targets backed.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
