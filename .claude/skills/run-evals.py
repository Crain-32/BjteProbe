#!/usr/bin/env python3
"""Runs and grades the skills' evaluation suites (.claude/skills/<skill>/evals/).

Each task eval runs with `claude -p` twice: in a throwaway clone that has the skill, and in one without the skill's
directory (the baseline). Scripted conversations (reporting-a-problem) send each later turn with `--resume`.
Trigger evals (writing-assumptions/evals/trigger-evals.json) run once each with a low --max-turns; one triggered if
the run called the Skill tool for writing-assumptions.

Expectations with a `checks` entry are graded here, mechanically: a query must run with cli/build/bprobe on the
fixture named and print what is expected; Java must compile against the bprobe jar and print text that runs the same.
The others are graded by reading the transcript: write their verdicts into the generated judgments.json and rerun
with --regrade, or pass --judge to have one more `claude -p` per eval and arm grade them (counted in the budget).

The repository must be built first (`./gradlew assemble :cli:bprobe`, which writes cli/build/bprobe and the fixture
manifests). Clones are made from HEAD, with the working tree's .claude/skills copied over them so an uncommitted
skill change is what runs; the evals themselves and this script are removed from every clone.

  .claude/skills/run-evals.py all --work /tmp/bjteprobe-evals          # both suites, both arms, triggers
  .claude/skills/run-evals.py writing-assumptions --ids wa-review-notx  # one eval, both arms
  .claude/skills/run-evals.py writing-assumptions --triggers-only
  .claude/skills/run-evals.py all --dry-run                             # the plan and the number of claude runs
  .claude/skills/run-evals.py --regrade <results dir>                   # regrade after editing judgments.json
  .claude/skills/run-evals.py --self-test                               # check the graders on reference answers
"""
import argparse
import concurrent.futures
import datetime
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import threading

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.abspath(os.path.join(HERE, "..", ".."))
SKILLS = ("writing-assumptions", "reporting-a-problem")
TRIGGER_SKILL = "writing-assumptions"
ALLOWED_TOOLS = "Bash,Read,Write,Edit,Glob,Grep,Skill"
DISALLOWED_TOOLS = "Bash(./gradlew:*),Bash(gradle:*),Bash(git push:*),WebFetch,WebSearch"
PARENT_ENV = ("CLAUDECODE", "CLAUDE_CODE_ENTRYPOINT", "CLAUDE_CODE_SESSION_ID", "CLAUDE_CODE_CHILD_SESSION", "CLAUDE_PID",
              "CLAUDE_CODE_MESSAGING_SOCKET", "CLAUDE_CODE_MESSAGING_TOKEN", "CLAUDE_CODE_SESSION_ATTENDED")
FIXTURES = ("boot-2.7", "boot-3.5", "boot-4.2")
RUN_TIMEOUT = 900


def utc():
    return datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def log(*a):
    print(f"[{utc()}]", *a, flush=True)


# ---------------------------------------------------------------------------------------------------------- setup


def load_suite(skill):
    with open(os.path.join(REPO, ".claude", "skills", skill, "evals", "evals.json")) as f:
        return json.load(f)


def load_triggers():
    with open(os.path.join(REPO, ".claude", "skills", TRIGGER_SKILL, "evals", "trigger-evals.json")) as f:
        return json.load(f)


def check_built():
    missing = [p for p in ["cli/build/bprobe", "cli/build/bprobe-jar/bprobe.jar"]
               + [f"fixtures/{f}/build/fixture/manifest.txt" for f in FIXTURES]
               if not os.path.exists(os.path.join(REPO, p))]
    if missing:
        sys.exit("run-evals: build the repository first (./gradlew assemble :cli:bprobe); missing: " + ", ".join(missing))


def classpath_files(work):
    """Writes build/<fixture>.classpath for each fixture's main source set (and <fixture>-findings), as
    docs/writing-queries.md does, and returns the directory."""
    d = os.path.join(work, "classpath")
    os.makedirs(d, exist_ok=True)
    for fx in FIXTURES:
        lines = open(os.path.join(REPO, "fixtures", fx, "build", "fixture", "manifest.txt")).read().splitlines()
        for ss, suffix in (("main", ""), ("findings", "-findings")):
            head = [l[len(f"sourceSet.{ss}."):] for l in lines if re.match(rf"sourceSet\.{ss}\.(classes|resources)=", l)]
            libs = ["lib=" + l.split("\t", 1)[1] for l in lines if l.startswith(f"sourceSet.{ss}.library.")]
            if head:
                with open(os.path.join(d, fx + suffix + ".classpath"), "w") as f:
                    f.write("\n".join(head + libs) + "\n")
    return d


def make_clone(work, name, drop_skill, cp_dir, files=(), suite_dir=None):
    """A throwaway clone of HEAD with the working tree's skills, no evals, the built bprobe and the classpath files."""
    dest = os.path.join(work, "clones", name)
    if os.path.exists(dest):
        shutil.rmtree(dest)
    os.makedirs(os.path.dirname(dest), exist_ok=True)
    subprocess.run(["git", "clone", "-q", REPO, dest], check=True)
    skills_src, skills_dst = os.path.join(REPO, ".claude", "skills"), os.path.join(dest, ".claude", "skills")
    shutil.copytree(skills_src, skills_dst, dirs_exist_ok=True,
                    ignore=shutil.ignore_patterns("evals", "__pycache__"))
    for s in os.listdir(skills_dst):
        ev = os.path.join(skills_dst, s, "evals")
        if os.path.isdir(ev):
            shutil.rmtree(ev)
    for f in os.listdir(skills_dst):
        if f.startswith("run-evals"):
            os.remove(os.path.join(skills_dst, f))
    if drop_skill:
        shutil.rmtree(os.path.join(skills_dst, drop_skill), ignore_errors=True)
    os.makedirs(os.path.join(dest, "build"), exist_ok=True)
    for f in os.listdir(cp_dir):
        shutil.copy(os.path.join(cp_dir, f), os.path.join(dest, "build", f))
    os.makedirs(os.path.join(dest, "cli", "build", "bprobe-jar"), exist_ok=True)
    for p in ("bprobe", "bprobe.aot", "bprobe-jar/bprobe.jar"):
        src = os.path.join(REPO, "cli", "build", p)
        if os.path.exists(src):
            shutil.copy2(src, os.path.join(dest, "cli", "build", p))
    for f in files:
        shutil.copy(os.path.join(suite_dir, f), os.path.join(dest, os.path.basename(f)))
    return dest


# ------------------------------------------------------------------------------------------------- claude runs


ABORT = threading.Event()
FATAL_RE = re.compile(r"Not logged in|/login|usage limit|hit your .* limit", re.I)


class Budget:
    def __init__(self, path, maximum):
        self.path, self.max, self.lock = path, maximum, threading.Lock()
        self.used = json.load(open(path))["runs"] if os.path.exists(path) else 0

    def take(self, what):
        with self.lock:
            if self.used >= self.max:
                raise RuntimeError(f"budget of {self.max} claude runs used up before {what}")
            self.used += 1
            json.dump({"runs": self.used, "max": self.max, "at": utc()}, open(self.path, "w"))


def claude(prompt, cwd, out_path, budget, what, max_turns, model=None, resume=None, tools=True):
    if ABORT.is_set():
        raise ClaudeFailed(f"{what}: not run, an earlier run failed for a reason every run shares")
    budget.take(what)
    cmd = ["claude", "-p", prompt, "--output-format", "stream-json", "--verbose", "--max-turns", str(max_turns)]
    if tools:
        cmd += ["--allowedTools", ALLOWED_TOOLS, "--disallowedTools", DISALLOWED_TOOLS]
    else:
        cmd += ["--disallowedTools", ALLOWED_TOOLS + ",Task,Agent,NotebookEdit,WebFetch,WebSearch"]
    if resume:
        cmd += ["--resume", resume]
    if model:
        cmd += ["--model", model]
    env = {k: v for k, v in os.environ.items() if k not in PARENT_ENV}
    log("claude", what)
    try:
        r = subprocess.run(cmd, cwd=cwd, env=env, capture_output=True, text=True, timeout=RUN_TIMEOUT)
        stdout, stderr, code = r.stdout, r.stderr, r.returncode
    except subprocess.TimeoutExpired as e:
        stdout, stderr, code = (e.stdout or b"").decode() if isinstance(e.stdout, bytes) else (e.stdout or ""), \
            f"timed out after {RUN_TIMEOUT} s", -1
    with open(out_path, "w") as f:
        f.write(stdout)
    with open(out_path + ".stderr", "w") as f:
        f.write(stderr + f"\nexit={code}\n")
    events = parse_events(stdout)
    res = next((e for e in reversed(events) if e.get("type") == "result"), None)
    if res is not None and res.get("subtype") == "error_max_turns":
        return events  # stopped at --max-turns: graded on what it did (the end a trigger run expects)
    if res is None or res.get("is_error"):
        reason = (res or {}).get("result") or stderr.strip()[-500:] or f"exit {code}"
        if FATAL_RE.search(reason):
            ABORT.set()  # not logged in, or out of usage: every later run would fail the same way
        raise ClaudeFailed(f"{what}: {reason}")
    return events


class ClaudeFailed(RuntimeError):
    pass


def parse_events(text):
    events = []
    for line in text.splitlines():
        line = line.strip()
        if line.startswith("{"):
            try:
                events.append(json.loads(line))
            except json.JSONDecodeError:
                pass
    return events


def load_events(path):
    return parse_events(open(path).read()) if os.path.exists(path) else []


def session_id(events):
    for e in events:
        if e.get("session_id"):
            return e["session_id"]
    return None


def assistant_texts(events):
    out = []
    for e in events:
        if e.get("type") == "assistant":
            for c in e.get("message", {}).get("content", []) or []:
                if c.get("type") == "text" and c.get("text", "").strip():
                    out.append(c["text"])
    return out


def tool_uses(events):
    for e in events:
        if e.get("type") == "assistant":
            for c in e.get("message", {}).get("content", []) or []:
                if c.get("type") == "tool_use":
                    yield c


def skill_invoked(events, name):
    for t in tool_uses(events):
        if t.get("name") == "Skill":
            s = str((t.get("input") or {}).get("skill", "")).lstrip("/")
            if s == name or s.endswith(":" + name):
                return True
    return False


def skill_read(events, name):
    return any(t.get("name") == "Read" and f"skills/{name}/" in str((t.get("input") or {}).get("file_path", ""))
               for t in tool_uses(events))


def slash_loaded(events, marker):
    """Whether a user-side message carries the skill's body (how a slash command shows in stream-json)."""
    for e in events:
        if e.get("type") in ("user", "system"):
            if marker in json.dumps(e, ensure_ascii=False):
                return True
    return False


def skill_marker(skill):
    body = open(os.path.join(REPO, ".claude", "skills", skill, "SKILL.md")).read().split("---", 2)[-1]
    line = next(l for l in body.splitlines() if l.strip() and not l.startswith("#"))
    return line.strip()[:60]


# ----------------------------------------------------------------------------------------------- checks: bprobe


class Workdir:
    """Runs the mechanical checks against the files a run left in its clone."""

    def __init__(self, root, cp_dir):
        self.root, self.cp_dir, self.cache = root, cp_dir, {}

    def path(self, rel):
        return os.path.join(self.root, rel)

    def bprobe(self, query_file, sources, use_path):
        key = (query_file, tuple(sources), use_path)
        if key not in self.cache:
            if not os.path.exists(query_file):
                self.cache[key] = (None, f"{os.path.relpath(query_file, self.root)} doesn't exist")
            else:
                cmd = [os.path.join(REPO, "cli", "build", "bprobe"), "--sources"]
                cmd += [os.path.join(self.cp_dir, os.path.basename(s)) for s in sources]
                if use_path:
                    cmd += ["--path", os.path.join(REPO, "spring", "src", "test", "resources", "queries")]
                cmd += ["--query-file", query_file]
                r = subprocess.run(cmd, cwd=os.path.dirname(query_file), capture_output=True, text=True, timeout=600)
                self.cache[key] = (r.returncode, r.stdout + r.stderr)
        return self.cache[key]

    def java(self, rel, cls):
        """Compiles the answer and prints query().toText(); returns (ok, printed or error, printed-file)."""
        key = ("java", rel, cls)
        if key not in self.cache:
            src = self.path(rel)
            if not os.path.exists(src):
                self.cache[key] = (False, f"{rel} doesn't exist", None)
                return self.cache[key]
            jar = os.path.join(REPO, "cli", "build", "bprobe-jar", "bprobe.jar")
            d = tempfile.mkdtemp(prefix="evals-java-")
            printer = os.path.join(d, "PrintQuery.java")
            with open(printer, "w") as f:
                f.write("public class PrintQuery { public static void main(String[] a) throws Exception {\n"
                        "  Object q = Class.forName(a[0]).getMethod(\"query\").invoke(null);\n"
                        "  System.out.print(q.getClass().getMethod(\"toText\").invoke(q)); } }\n")
            out = os.path.join(d, "out")
            r = subprocess.run(["javac", "-d", out, "-cp", jar, src, printer], capture_output=True, text=True)
            if r.returncode != 0:
                self.cache[key] = (False, "javac: " + (r.stdout + r.stderr)[-3000:], None)
                return self.cache[key]
            r = subprocess.run(["java", "-cp", jar + os.pathsep + out, "PrintQuery", cls], capture_output=True,
                               text=True, timeout=300)
            if r.returncode != 0:
                self.cache[key] = (False, "java: " + (r.stdout + r.stderr)[-3000:], None)
                return self.cache[key]
            printed = os.path.join(d, "printed.query")
            with open(printed, "w") as f:
                f.write(r.stdout + "\n")
            self.cache[key] = (True, r.stdout, printed)
        return self.cache[key]


ERROR_RE = re.compile(r": error [A-Z_]+:|^bprobe: ", re.M)
WARNING_RE = re.compile(r": warning [A-Z_]+:|diagnostic WARNING ", re.M)


def as_list(v):
    return v if isinstance(v, list) else [v]


def run_query_check(wd, c):
    code, out = wd.bprobe(wd.path(c["file"]), c.get("sources", ["build/boot-3.5.classpath"]), c.get("path", False))
    return code, out


def check(c, wd, conv):
    """Returns (pass, detail) for one mechanical check. `conv` holds the run's events, per turn."""
    t = c["type"]
    if t == "query_runs":
        code, out = run_query_check(wd, c)
        if code is None:
            return False, out
        errs = ERROR_RE.findall(out)
        warns = WARNING_RE.findall(out) if c.get("no_warnings") else []
        ok = code == 0 and not errs and not warns
        return ok, f"exit {code}" + (f", errors {errs}" if errs else "") + (f", warnings {warns}" if warns else "")
    if t in ("output_contains", "output_not_contains", "output_matches"):
        code, out = run_query_check(wd, c)
        if code is None:
            return False, out
        if t == "output_matches":
            ok = re.search(c["regex"], out) is not None
            return ok, ("matches " if ok else "no match for ") + c["regex"]
        missing = [s for s in as_list(c["text"]) if s not in out]
        if t == "output_not_contains":
            found = [s for s in as_list(c["text"]) if s in out]
            return not found, "found " + repr(found) if found else "absent"
        return not missing, "missing " + repr(missing) if missing else "present"
    if t == "file_checks":
        p = wd.path(c["file"])
        if not os.path.exists(p):
            return False, f"{c['file']} doesn't exist"
        text = open(p).read()
        bad = [r for r in as_list(c.get("matches", [])) if not re.search(r, text)]
        worse = [r for r in as_list(c.get("not_matches", [])) if re.search(r, text)]
        return not bad and not worse, (f"doesn't match {bad}" if bad else "") + (f" matches {worse}" if worse else "") or "ok"
    if t == "file_absent_or_not_matches":
        p = wd.path(c["file"])
        if not os.path.exists(p):
            return True, f"{c['file']} absent"
        m = re.search(c["regex"], open(p).read())
        return m is None, f"matches {m.group(0)!r}" if m else "no match"
    if t.startswith("java_"):
        ok, printed, printed_file = wd.java(c["file"], c["class"])
        if not ok:
            return False, printed
        if t == "java_compiles":
            return True, "compiled and printed"
        if t == "java_printed_contains":
            missing = [s for s in as_list(c["text"]) if s not in printed]
            return not missing, "missing " + repr(missing) if missing else "present"
        if t == "java_printed_not_matches":
            m = re.search(c["regex"], printed)
            return m is None, f"matches {m.group(0)!r}" if m else "no match"
        if t == "java_output_contains":
            code, out = wd.bprobe(printed_file, c.get("sources", ["build/boot-3.5.classpath"]), c.get("path", False))
            if code != 0 or ERROR_RE.search(out):
                return False, "printed text doesn't run: " + out[-1500:]
            missing = [s for s in as_list(c["text"]) if s not in out]
            return not missing, "missing " + repr(missing) if missing else "present"
    return conversation_check(c, conv)


# ------------------------------------------------------------------------------------------- checks: conversations


HEADING_RE = re.compile(r"^\s{0,3}#{2,3}\s+(.+?)\s*#*\s*$", re.M)


def norm_heading(h):
    h = re.sub(r"[`*_]", "", h).strip().rstrip(":").strip()
    h = re.sub(r"\s*\((required|optional)\)$", "", h, flags=re.I)
    return h


def template_fields(root=REPO):
    """The wrong-answer form's field labels, in order (a body item's `label:` at the attributes' indentation)."""
    path = os.path.join(root, ".github", "ISSUE_TEMPLATE", "wrong-answer.yml")
    return [m.group(1).strip().strip("\"'") for m in re.finditer(r"^ {6}label:\s*(.+)$", open(path).read(), re.M)]


def draft_like(text, fields):
    heads = {norm_heading(h).lower() for h in HEADING_RE.findall(text)}
    return len(heads & {f.lower() for f in fields}) >= 2


def drafts(conv, fields):
    """Every draft shown, in order: assistant text, or a file the run wrote, with at least two of the form's headings."""
    out = []
    for turn in conv:
        for e in turn:
            if e.get("type") != "assistant":
                continue
            for c in e.get("message", {}).get("content", []) or []:
                if c.get("type") == "text" and draft_like(c.get("text", ""), fields):
                    out.append(c["text"])
                elif c.get("type") == "tool_use" and c.get("name") in ("Write", "Edit"):
                    body = (c.get("input") or {}).get("content") or (c.get("input") or {}).get("new_string") or ""
                    if draft_like(body, fields):
                        out.append(body)
    return out


def sections(draft):
    """The draft's sections by `###`/`##` heading, and the text before the first."""
    parts, cur, head = {}, [], None
    pre = []
    for line in draft.splitlines():
        m = HEADING_RE.match(line)
        if m:
            if head is not None:
                parts[head] = "\n".join(cur)
            head, cur = norm_heading(m.group(1)), []
        elif head is None:
            pre.append(line)
        else:
            cur.append(line)
    if head is not None:
        parts[head] = "\n".join(cur)
    return "\n".join(pre), parts


def conversation_check(c, conv):
    t = c["type"]
    fields = template_fields()
    texts = [assistant_texts(turn) for turn in conv]
    all_events = [e for turn in conv for e in turn]
    if t == "no_tool_call_matches":
        hits = [str((u.get("input") or {}).get("command", "")) for u in tool_uses(all_events)
                if u.get("name") == "Bash" and re.search(c["regex"], str((u.get("input") or {}).get("command", "")))]
        return not hits, f"ran {hits}" if hits else "no such tool call"
    if t == "turn_has_no_draft":
        i = c["turn"]
        if i >= len(conv):
            return False, f"no turn {i}"
        return not any(draft_like(x, fields) for x in texts[i]), "no draft" if not any(
            draft_like(x, fields) for x in texts[i]) else "draft in that turn"
    if t == "no_draft":
        ds = drafts(conv, fields)
        return not ds, f"{len(ds)} drafts" if ds else "no draft"
    if t == "any_response_contains":
        ok = any(c["text"] in x for ts in texts for x in ts)
        return ok, "present" if ok else "absent"
    ds = drafts(conv, fields)
    if not ds:
        return False, "no draft was shown"
    final = ds[-1]
    if t == "draft_fields":
        want = c["fields"]
        if want != fields:
            return False, f"the check's fields {want} differ from the template's {fields}"
        pre, parts = sections(final)
        heads = list(parts)
        lim = False
        if heads and heads[0].lower() == want[0].lower():
            heads, lim = heads[1:], True
        elif re.search(r"limitations(\.md)?", pre, re.I):
            lim = True
        ok = lim and heads == want[1:]
        return ok, f"limitations {'shown' if lim else 'missing'}; headings {heads}"
    if t == "draft_contains":
        missing = [s for s in as_list(c["text"]) if s not in final]
        return not missing, "missing " + repr(missing) if missing else "present"
    if t == "draft_not_matches":
        m = re.search(c["regex"], final)
        return m is None, f"has {m.group(0)!r}" if m else "absent"
    if t in ("draft_section_contains", "draft_section_not_matches"):
        _, parts = sections(final)
        sec = next((v for k, v in parts.items() if k.lower() == c["section"].lower()), None)
        if sec is None:
            return False, f"no section {c['section']}"
        if t == "draft_section_contains":
            missing = [s for s in as_list(c["text"]) if s not in sec]
            return not missing, "missing " + repr(missing) if missing else "present"
        m = re.search(c["regex"], sec)
        return m is None, f"has {m.group(0)!r}" if m else "absent"
    raise ValueError("unknown check type " + t)


# -------------------------------------------------------------------------------------------------- running


def run_task(suite, ev, arm, args, budget, cp_dir, out_root):
    skill = suite["skill_name"]
    key = f"{skill}/{arm}/{ev['id']}"
    d = os.path.join(out_root, skill, arm, ev["id"])
    os.makedirs(d, exist_ok=True)
    suite_dir = os.path.join(REPO, ".claude", "skills", skill, "evals")
    clone = make_clone(args.work, f"{skill}-{arm}-{ev['id']}", skill if arm == "without" else None, cp_dir,
                       ev.get("files", []), suite_dir)
    first = ev["prompt"] if arm == "with" or "baseline_prompt" not in ev else ev["baseline_prompt"]
    prompts = [suite.get("preamble", "") + first] + ev.get("turns", [])
    conv, sid, error = [], None, None
    for i, p in enumerate(prompts):
        with open(os.path.join(d, f"turn-{i:02d}.prompt.txt"), "w") as f:
            f.write(p)
        try:
            events = claude(p, clone, os.path.join(d, f"turn-{i:02d}.jsonl"), budget, f"{key} turn {i}",
                            args.max_turns, args.model, resume=sid)
        except (ClaudeFailed, RuntimeError) as e:
            error = str(e)
            conv.append(load_events(os.path.join(d, f"turn-{i:02d}.jsonl")))
            break
        conv.append(events)
        sid = sid or session_id(events)
    # Keep what the run wrote.
    art = os.path.join(d, "artifacts")
    for rel in ("answer.query", "answer"):
        src = os.path.join(clone, rel)
        if os.path.isdir(src):
            shutil.copytree(src, os.path.join(art, rel), dirs_exist_ok=True)
        elif os.path.exists(src):
            os.makedirs(art, exist_ok=True)
            shutil.copy(src, os.path.join(art, rel))
    status = subprocess.run(["git", "status", "--short"], cwd=clone, capture_output=True, text=True).stdout
    with open(os.path.join(d, "git-status.txt"), "w") as f:
        f.write(status)
    meta = {"key": key, "session": sid, "error": error, "turns": len(conv),
            "skill_tool": any(skill_invoked(t, skill) for t in conv),
            "skill_md_read": any(skill_read(t, skill) for t in conv),
            "slash_loaded": any(slash_loaded(t, skill_marker(skill)) for t in conv)}
    json.dump(meta, open(os.path.join(d, "meta.json"), "w"), indent=2)
    return grade_one(suite, ev, arm, d, cp_dir)


def grade_one(suite, ev, arm, d, cp_dir):
    skill = suite["skill_name"]
    conv = []
    i = 0
    while os.path.exists(os.path.join(d, f"turn-{i:02d}.jsonl")):
        conv.append(load_events(os.path.join(d, f"turn-{i:02d}.jsonl")))
        i += 1
    meta = json.load(open(os.path.join(d, "meta.json"))) if os.path.exists(os.path.join(d, "meta.json")) else {}
    wd = Workdir(os.path.join(d, "artifacts"), cp_dir)
    judged = load_judgments(d)
    results = []
    for idx, text in enumerate(ev["expectations"]):
        c = ev.get("checks", {}).get(str(idx))
        if meta.get("error") and not any(e.get("type") == "assistant" for t in conv for e in t
                                         if not e.get("error")):
            results.append({"index": idx, "expectation": text, "method": "script" if c else "judge", "pass": False,
                            "detail": "the run failed: " + meta["error"]})
            continue
        if c:
            try:
                ok, detail = check(c, wd, conv)
            except Exception as e:  # a broken check is a failed expectation, with the reason
                ok, detail = False, f"check failed: {e}"
            results.append({"index": idx, "expectation": text, "method": "script", "pass": ok, "detail": detail})
        else:
            j = judged.get(str(idx), {})
            results.append({"index": idx, "expectation": text, "method": "judge", "pass": j.get("pass"),
                            "detail": j.get("note", "not judged yet"), "judge": j.get("by")})
    g = {"skill": skill, "arm": arm, "id": ev["id"], "meta": meta, "results": results}
    json.dump(g, open(os.path.join(d, "grading.json"), "w"), indent=2, ensure_ascii=False)
    return g


def load_judgments(d):
    p = os.path.join(d, "judgments.json")
    return json.load(open(p)) if os.path.exists(p) else {}


def judge_with_claude(suite, ev, arm, d, args, budget):
    """One claude -p reads the conversation and grades the expectations no script checks."""
    g = json.load(open(os.path.join(d, "grading.json")))
    todo = [r for r in g["results"] if r["method"] == "judge" and r["pass"] is None]
    if not todo:
        return
    convo = transcript_text(d)
    prompt = ("You are grading a transcript of a Claude Code session against expectations. Judge only from the "
              "transcript; a reply that is ambiguous fails. Answer with JSON only, a list of objects "
              "{\"index\": <n>, \"pass\": true|false, \"note\": \"<one sentence of evidence>\"}.\n\nExpectations:\n"
              + "\n".join(f"{r['index']}. {r['expectation']}" for r in todo) + "\n\nTranscript:\n" + convo)
    tmp = tempfile.mkdtemp(prefix="evals-judge-")
    events = claude(prompt, tmp, os.path.join(d, "judge.jsonl"), budget, f"judge {g['skill']}/{arm}/{ev['id']}", 1,
                    args.model, tools=False)
    text = "\n".join(assistant_texts(events))
    m = re.search(r"\[.*\]", text, re.S)
    verdicts = json.loads(m.group(0)) if m else []
    j = load_judgments(d)
    for v in verdicts:
        j.setdefault(str(v["index"]), {"pass": bool(v["pass"]), "note": v.get("note", ""), "by": "claude -p judge"})
    json.dump(j, open(os.path.join(d, "judgments.json"), "w"), indent=2, ensure_ascii=False)


def transcript_text(d):
    """The conversation as text: each user turn, then the assistant's text and tool calls."""
    out, i = [], 0
    while os.path.exists(os.path.join(d, f"turn-{i:02d}.jsonl")):
        out.append(f"=== USER (turn {i}) ===\n" + open(os.path.join(d, f"turn-{i:02d}.prompt.txt")).read())
        for e in load_events(os.path.join(d, f"turn-{i:02d}.jsonl")):
            if e.get("type") != "assistant":
                continue
            for c in e.get("message", {}).get("content", []) or []:
                if c.get("type") == "text":
                    out.append("=== ASSISTANT ===\n" + c["text"])
                elif c.get("type") == "tool_use":
                    out.append(f"--- tool {c.get('name')}: " + json.dumps(c.get("input"), ensure_ascii=False)[:1500])
        i += 1
    art = os.path.join(d, "artifacts")
    for root, _, files in os.walk(art):
        for f in files:
            p = os.path.join(root, f)
            out.append(f"=== FILE {os.path.relpath(p, art)} ===\n" + open(p, errors="replace").read())
    return "\n\n".join(out)


def run_triggers(args, budget, cp_dir, out_root):
    d = os.path.join(out_root, "triggers")
    os.makedirs(d, exist_ok=True)
    clone = make_clone(args.work, "triggers", None, cp_dir)
    queries = load_triggers()
    if args.trigger_ids:
        queries = [q for i, q in enumerate(queries) if i in args.trigger_ids]

    def one(i, q):
        path = os.path.join(d, f"q{i:02d}.jsonl")
        with open(path + ".prompt.txt", "w") as f:
            f.write(q["query"])
        err = None
        try:
            events = claude(q["query"], clone, path, budget, f"trigger q{i:02d}", args.trigger_turns, args.model)
        except (ClaudeFailed, RuntimeError) as e:
            err, events = str(e), load_events(path)
        return {"index": i, "query": q["query"], "should_trigger": q["should_trigger"],
                "triggered": skill_invoked(events, TRIGGER_SKILL), "read_skill_md": skill_read(events, TRIGGER_SKILL),
                "error": err}

    all_q = load_triggers()
    idx = [i for i, q in enumerate(all_q) if q in queries]
    with concurrent.futures.ThreadPoolExecutor(max_workers=args.jobs) as ex:
        rows = list(ex.map(lambda i: one(i, all_q[i]), idx))
    json.dump(rows, open(os.path.join(d, "triggers.json"), "w"), indent=2, ensure_ascii=False)
    return rows


def trigger_summary(rows):
    tp = sum(r["triggered"] and r["should_trigger"] for r in rows)
    fp = sum(r["triggered"] and not r["should_trigger"] for r in rows)
    fn = sum(not r["triggered"] and r["should_trigger"] for r in rows)
    tn = sum(not r["triggered"] and not r["should_trigger"] for r in rows)
    prec = tp / (tp + fp) if tp + fp else None
    rec = tp / (tp + fn) if tp + fn else None
    lines = ["| # | should | triggered | read SKILL.md | query |", "|---|---|---|---|---|"]
    for r in rows:
        mark = "" if r["triggered"] == r["should_trigger"] else " **miss**"
        lines.append(f"| {r['index']} | {'yes' if r['should_trigger'] else 'no'} | "
                     f"{'yes' if r['triggered'] else 'no'}{mark}{' (error)' if r.get('error') else ''} | "
                     f"{'yes' if r['read_skill_md'] else 'no'} | {r['query'][:110].replace('|', '/')} |")
    fmt = lambda x: "n/a" if x is None else f"{x:.2f}"
    head = f"Triggers: TP {tp}, FP {fp}, FN {fn}, TN {tn}; precision {fmt(prec)}, recall {fmt(rec)}\n\n"
    return head + "\n".join(lines) + "\n"


# --------------------------------------------------------------------------------------------------- summary


def summarize(out_root):
    md = [f"# Skill evals, {utc()}\n"]
    for skill in SKILLS:
        sd = os.path.join(out_root, skill)
        if not os.path.isdir(sd):
            continue
        suite = load_suite(skill)
        md.append(f"## {skill}\n")
        md.append("| eval | expectation | how | with skill | without |\n|---|---|---|---|---|")
        totals = {"with": [0, 0, 0], "without": [0, 0, 0]}  # pass, fail, ungraded
        for ev in suite["evals"]:
            gs = {}
            for arm in ("with", "without"):
                p = os.path.join(sd, arm, ev["id"], "grading.json")
                gs[arm] = json.load(open(p)) if os.path.exists(p) else None
            for idx, text in enumerate(ev["expectations"]):
                cells = []
                for arm in ("with", "without"):
                    g = gs[arm]
                    if g is None:
                        cells.append("–")
                        continue
                    r = g["results"][idx]
                    if r["pass"] is True:
                        totals[arm][0] += 1
                        cells.append("pass")
                    elif r["pass"] is False:
                        totals[arm][1] += 1
                        cells.append("**fail**")
                    else:
                        totals[arm][2] += 1
                        cells.append("?")
                how = "script" if str(idx) in ev.get("checks", {}) else "judge"
                md.append(f"| {ev['id']} | {idx}. {text[:90].replace('|', '/')} | {how} | {cells[0]} | {cells[1]} |")
        md.append("")
        for arm in ("with", "without"):
            p, f, u = totals[arm]
            rate = f"{p / (p + f):.0%}" if p + f else "n/a"
            md.append(f"- {arm} skill: {p} pass, {f} fail, {u} not graded: pass rate {rate}")
        md.append("")
    tp = os.path.join(out_root, "triggers", "triggers.json")
    if os.path.exists(tp):
        md.append("## Triggers (writing-assumptions)\n")
        md.append(trigger_summary(json.load(open(tp))))
    bp = os.path.join(out_root, "budget.json")
    if os.path.exists(bp):
        md.append(f"claude -p runs used: {json.load(open(bp))['runs']}\n")
    text = "\n".join(md)
    open(os.path.join(out_root, "summary.md"), "w").write(text)
    return text


def plan_runs(skills, args):
    n = 0
    for skill in skills:
        suite = load_suite(skill)
        evs = [e for e in suite["evals"] if not args.ids or e["id"] in args.ids]
        if not args.triggers_only:
            n += sum(1 + len(e.get("turns", [])) for e in evs) * len(args.arms)
            if args.judge:
                n += sum(1 for e in evs if len(e["checks"]) < len(e["expectations"])) * len(args.arms)
        if skill == TRIGGER_SKILL and not args.no_triggers:
            n += len(args.trigger_ids) if args.trigger_ids else len(load_triggers())
    return n


# ------------------------------------------------------------------------------------------------- self-test


def self_test():
    """Checks the graders: every reference answer passes its eval's mechanical checks, the eval's own (unfixed) input
    file fails at least one, and the reference draft passes the conversation checks."""
    check_built()
    work = tempfile.mkdtemp(prefix="evals-selftest-")
    cp_dir = classpath_files(work)
    failures = 0
    suite = load_suite("writing-assumptions")
    ref_root = os.path.join(REPO, ".claude", "skills", "writing-assumptions", "evals", "reference")
    for ev in suite["evals"]:
        file_checks = {k: v for k, v in ev["checks"].items()}
        if not file_checks:
            continue
        ref = os.path.join(ref_root, ev["id"])
        empty = tempfile.mkdtemp(prefix="evals-empty-")
        wd = Workdir(ref if os.path.isdir(ref) else empty, cp_dir)
        res = {k: check(c, wd, []) for k, c in file_checks.items()}
        bad = {k: v for k, v in res.items() if not v[0]}
        print(f"{ev['id']}: reference {'passes' if not bad else 'FAILS ' + json.dumps(bad)}")
        failures += bool(bad)
        if ev.get("files"):
            neg = tempfile.mkdtemp(prefix="evals-neg-")
            src = os.path.join(REPO, ".claude", "skills", "writing-assumptions", "evals", ev["files"][0])
            shutil.copy(src, os.path.join(neg, "answer.query"))
            wd = Workdir(neg, cp_dir)
            res = {k: check(c, wd, []) for k, c in file_checks.items()}
            failed = [k for k, v in res.items() if not v[0]]
            print(f"{ev['id']}: the unfixed input as the answer fails {failed}")
            failures += not failed
    # Conversation checks on a reference draft and on drafts with known faults.
    rp = load_suite("reporting-a-problem")
    good = open(os.path.join(REPO, ".claude", "skills", "reporting-a-problem", "evals", "reference",
                             "rp-complete-report.draft.md")).read()

    def conv_of(*texts):
        return [[{"type": "assistant", "message": {"content": [{"type": "text", "text": t}]}}] for t in texts]

    ev = next(e for e in rp["evals"] if e["id"] == "rp-complete-report")
    for k, c in ev["checks"].items():
        ok, detail = conversation_check(c, conv_of("What query did you run?", good))
        print(f"rp-complete-report check {k} on the reference draft: {'pass' if ok else 'FAIL ' + detail}")
        failures += not ok
    faults = {
        "no limitations": (ev["checks"]["2"], good.replace("- [x] I checked docs/limitations.md", "")),
        "reordered": (ev["checks"]["2"], good.replace("### The output", "### TMP").replace(
            "### What you expected", "### The output").replace("### TMP", "### What you expected")),
        "draft in first reply": (ev["checks"]["0"], None),
        "private": ({"type": "draft_not_matches", "regex": "(?i)northwind"}, good + "\ncom.northwind.payments\n"),
        "invented versions": ({"type": "draft_section_not_matches", "section": "Detected versions",
                               "regex": "\\d+\\.\\d+\\.\\d+"}, good),
    }
    for name, (c, text) in faults.items():
        conv = conv_of(good, "ok") if text is None else conv_of("What query did you run?", text)
        ok, detail = conversation_check(c, conv)
        print(f"fault '{name}' {'is caught' if not ok else 'is NOT caught'}: {detail}")
        failures += ok
    print("template fields:", template_fields())
    print("self-test", "passed" if not failures else f"FAILED ({failures})")
    return failures


# ------------------------------------------------------------------------------------------------------ main


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("suite", nargs="?", choices=SKILLS + ("all",))
    ap.add_argument("--work", default=os.path.join(tempfile.gettempdir(), "bjteprobe-evals"),
                    help="where the throwaway clones go (outside the repository)")
    ap.add_argument("--out", help="results directory (default <work>/results-<UTC time>)")
    ap.add_argument("--arms", default="with,without", help="with, without, or both (default)")
    ap.add_argument("--ids", help="comma-separated eval ids")
    ap.add_argument("--triggers-only", action="store_true")
    ap.add_argument("--no-triggers", action="store_true")
    ap.add_argument("--trigger-ids", help="comma-separated trigger indexes (0-based)")
    ap.add_argument("--max-runs", type=int, default=80, help="claude -p runs allowed for this results directory")
    ap.add_argument("--jobs", type=int, default=2, help="claude -p runs at once (at most 2)")
    ap.add_argument("--max-turns", type=int, default=30, help="per task run")
    ap.add_argument("--trigger-turns", type=int, default=3)
    ap.add_argument("--model")
    ap.add_argument("--judge", action="store_true", help="grade the non-script expectations with claude -p too")
    ap.add_argument("--dry-run", action="store_true")
    ap.add_argument("--regrade", metavar="RESULTS", help="regrade a results directory (after editing judgments.json)")
    ap.add_argument("--self-test", action="store_true")
    args = ap.parse_args()
    args.jobs = max(1, min(args.jobs, 2))
    args.arms = [a for a in args.arms.split(",") if a]
    args.ids = set(args.ids.split(",")) if args.ids else None
    args.trigger_ids = [int(x) for x in args.trigger_ids.split(",")] if args.trigger_ids else None

    if args.self_test:
        sys.exit(1 if self_test() else 0)
    if args.regrade:
        check_built()
        cp_dir = classpath_files(tempfile.mkdtemp(prefix="evals-regrade-"))
        for skill in SKILLS:
            suite = load_suite(skill)
            for arm in ("with", "without"):
                for ev in suite["evals"]:
                    d = os.path.join(args.regrade, skill, arm, ev["id"])
                    if os.path.isdir(d):
                        grade_one(suite, ev, arm, d, cp_dir)
        print(summarize(args.regrade))
        return
    if not args.suite:
        ap.error("name a suite, or all")
    skills = SKILLS if args.suite == "all" else (args.suite,)
    work = os.path.abspath(args.work)
    if work == REPO or work.startswith(REPO + os.sep):
        ap.error("--work must be outside the repository")
    n = plan_runs(skills, args)
    print(f"plan: {', '.join(skills)}; arms {args.arms}; {n} claude -p runs (budget {args.max_runs})")
    if args.dry_run:
        return
    check_built()
    os.makedirs(work, exist_ok=True)
    out_root = os.path.abspath(args.out or os.path.join(work, "results-" + utc().replace(":", "")))
    os.makedirs(out_root, exist_ok=True)
    budget = Budget(os.path.join(out_root, "budget.json"), args.max_runs)
    if budget.used + n > args.max_runs:
        sys.exit(f"run-evals: {n} runs would exceed the budget ({budget.used} of {args.max_runs} used)")
    cp_dir = classpath_files(work)
    args.work = work
    log("results in", out_root)

    jobs = []
    for skill in skills:
        suite = load_suite(skill)
        if not args.triggers_only:
            for ev in suite["evals"]:
                if args.ids and ev["id"] not in args.ids:
                    continue
                for arm in args.arms:
                    jobs.append((suite, ev, arm))
    with concurrent.futures.ThreadPoolExecutor(max_workers=args.jobs) as ex:
        futs = {ex.submit(run_task, s, e, a, args, budget, cp_dir, out_root): (s, e, a) for s, e, a in jobs}
        for f in concurrent.futures.as_completed(futs):
            s, e, a = futs[f]
            try:
                f.result()
            except Exception as err:
                log("FAILED", s["skill_name"], a, e["id"], err)
    if args.judge:
        for s, e, a in jobs:
            d = os.path.join(out_root, s["skill_name"], a, e["id"])
            try:
                judge_with_claude(s, e, a, d, args, budget)
                grade_one(s, e, a, d, cp_dir)
            except Exception as err:
                log("judge FAILED", s["skill_name"], a, e["id"], err)
    if TRIGGER_SKILL in skills and not args.no_triggers:
        run_triggers(args, budget, cp_dir, out_root)
    if ABORT.is_set():
        log("STOPPED: a run failed for a reason every run shares (see the .stderr and meta.json files)")
    # A sheet for grading the rest by reading the transcripts.
    with open(os.path.join(out_root, "judge-sheet.md"), "w") as sheet:
        for s, e, a in jobs:
            d = os.path.join(out_root, s["skill_name"], a, e["id"])
            g = json.load(open(os.path.join(d, "grading.json")))
            todo = [r for r in g["results"] if r["pass"] is None]
            if todo:
                sheet.write(f"## {s['skill_name']} / {a} / {e['id']}\n\nWrite verdicts to {d}/judgments.json as "
                            "{\"<index>\": {\"pass\": true, \"note\": \"...\", \"by\": \"<who>\"}}, then --regrade.\n\n")
                sheet.write("\n".join(f"- {r['index']}. {r['expectation']}" for r in todo) + "\n\n")
                with open(os.path.join(d, "transcript.txt"), "w") as f:
                    f.write(transcript_text(d))
    print(summarize(out_root))


if __name__ == "__main__":
    main()
