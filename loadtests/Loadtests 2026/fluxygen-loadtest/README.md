# Fluxygen script load test (Camel 4.10.7), revision 2

## Flow shape

1. Read the 1 MB file. Check in the log that the body reaching the multicast really is that big (a failed-exchange dump of an earlier run showed a 2-user body).
2. Convert the body to `String` once, before the multicast, so every branch shares the same String.
3. Multicast with 10 branches, one per script. The "LoadTestEnd" chain hangs off the G5 branch only, so it measures the whole run only while the multicast is sequential and G5 is the last destination.
4. Each branch replaces the body with its result. Simple scripts go in a Set Body step. Groovy scripts go in a Script step, where the last expression becomes the new body.

## Scripts

| File | What it does | Pressure |
|---|---|---|
| s1-hash-body | SHA-256 of the body | CPU, one temporary byte[] |
| s2-replace-text | `replace` on the body | one new ~1 MB String |
| s3-body-one-line | `bodyOneLine` | one new ~1 MB String |
| s4-header-value | uuid + timestamp + random + thread name | tiny, baseline / noise |
| s5-xpath | `xpath` on user #1000 | DOM of the whole document (needs camel-xpath) |
| g1-xmlslurper-stats | XmlSlurper, count users, top e-mail domain | GPathResult tree, ~3800 users |
| g2-xmlparser-stringbuilder | XmlParser tree, writes a new XML document with a StringBuilder | heaviest heap: tree + builder + output |
| g3-hash-and-encode | 3 digests, 10x chained digest, Base64 encode and decode | CPU, large byte[] and Strings |
| g4-regex-text-processing | closure-based regex replace, readLines, sort | many small short-lived objects (young GC) |
| g5-dynamic-class-generation | 25 x sandbox `evaluate()` with unique source | class generation, Metaspace, compile CPU |

## What changed in revision 2 (and why)

The first log showed five failing branches:

| Script | Error | Cause | Fix |
|---|---|---|---|
| s1 | `expected symbol functionEnd but was eol ... ${bodyAs(String` | Camel's `hash(` function cuts its argument at the first `)`, so a nested `${bodyAs(String)}` breaks | `${hash(${body},SHA-256)}` (no `)` or `,` inside the nested part) |
| s2 | `Valid syntax: ${replace(from,to,expression)}` | `replace(` splits on every comma and cuts at the first `)`, so a nested `replace` is impossible | one `replace` per Set Body step; the 2-argument form works on the body |
| g2 | `groovy.xml.MarkupBuilder#invokeMethod not whitelisted` | builder DSL calls go through `invokeMethod`, which the deployed sandbox denies | rebuilt on `StringBuilder` (the repo already allows builder DSLs from Oct 28 2026) |
| g3 | `cannot construct java.io.ByteArrayOutputStream` | not in `whitelist.conf` | GZIP removed (re-add instructions are in the script's comment) |
| g5 | `cannot construct groovy.lang.GroovyShell` | `GroovyShell`, `GroovyClassLoader` and `Eval` are denied on purpose: they compile code without the sandbox | uses the sandbox's own `evaluate(String)`, which still generates a class per call |

## What was tested

- Groovy scripts: run against a generated 1 MB file (3845 users, same layout as yours) with a harness that mimics the bindings, on plain Groovy 3.0.24. The sandbox itself could not be run here, so each script was checked by reading `GroovySandboxExecutor` and the sample `whitelist.conf` in assimbly/custom-components. If a script is still denied, the error names the exact `class#method`; add that line to `~/.assimbly/groovy/whitelist.conf` (hot-reloaded).
- Simple scripts: checked against the Camel 4.10.7 source (`SimpleFunctionExpression`, `SimpleExpressionBuilder`), not executed.
- s5 returns nothing when the body has fewer than 1000 users; lower the index if needed.
- g5 needs a sandbox build that includes `evaluate()` support (custom-components commit 5828af1, Oct 27 2026, shipped in 5.0.10). Without it G5 will be rejected with a sandbox denial.

## Watching CPU and memory

- GC and heap: `-Xlog:gc*:file=gc.log` or `jcmd <pid> GC.heap_info`
- Class generation: `jcmd <pid> VM.metaspace` and `jcmd <pid> GC.class_histogram`
- One recording for everything: `jcmd <pid> JFR.start duration=120s filename=run.jfr`
- Run it a few times with the same input size. The first minute includes JIT warm-up and Groovy compilation.
