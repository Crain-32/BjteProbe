---
name: reporting-a-problem
description: Walks you through reporting a wrong BjteProbe answer, step by step, and drafts the GitHub issue from the wrong-answer template.
disable-model-invocation: true
---

# Reporting a problem

Guide the user through filing a wrong-answer report for BjteProbe.
The issue form is [.github/ISSUE_TEMPLATE/wrong-answer.yml](../../../.github/ISSUE_TEMPLATE/wrong-answer.yml); the report you draft fills exactly its fields, in its order.
Work one step at a time, and ask for what's missing rather than inventing it.
Never put anything in the report the user hasn't seen and agreed to: it is about their service, and it will be public.

## 1. The query and its output

Ask for the query they ran, the `bprobe` command line (with any `--with` or `--assume`), and the full output, including the evidence lines under each row.
If they only have part of it, help them rerun it, keeping the default text output so the evidence lines are there.
Ask which row is wrong, what they expected, and what in their code shows it.

## 2. Check the limitations

Read [docs/limitations.md](../../../docs/limitations.md) and look for the answer they got.
If it's listed as expected (an UNKNOWN that is deliberate, for instance), show them the passage and explain why.
If an assumption would decide it, say so: the `writing-assumptions` skill covers that.
Continue only if the user still thinks the answer is wrong.

## 3. The detected versions

Have them run, against the same `--sources`:

```sh
echo 'with domain spring { from component c select c.name, c.version }' | bprobe --sources <your service>
bprobe --version
```

## 4. The smallest code that shows it

Ask whether they can share code.
If they can, help them cut it down to the smallest class or two that still gives the wrong answer, with no names, hosts or secrets from their service.
If they can't, that's fine; leave the field empty.

## 5. Draft the issue

Write the draft into the scratchpad as Markdown, one `###` heading per form field (Limitations with its box ticked, The query, The output, What you expected, Detected versions, Smallest code that shows it), and show it to the user.
Point out anything that looks private: package names, hostnames, URLs, credentials, internal property values.
Edit it until they're happy.

## 6. File it

Ask before filing anything.
If they agree and `gh` is signed in, file it with:

```sh
gh issue create --repo Crain-32/BjteProbe --title "Wrong answer: <one line>" --label "wrong answer" --body-file <draft>
```

If the label doesn't exist on the repository, file without `--label`.
Otherwise give them the draft and the link https://github.com/Crain-32/BjteProbe/issues/new?template=wrong-answer.yml to paste it into.
