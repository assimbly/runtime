# Assimbly Runtime Load & Regression Test Plan (2026)

## Goal Description
Evaluate performance, resource usage, and Java memory behavior of the **Assimbly Runtime (Production Container ~9.8–10 GiB)** across hardware platforms (AWS ECS i8 vs. Scaleway Intel vs. Scaleway ARM), software stack upgrades (JDK 21 + Camel 4.10.x vs. JDK 25 + Camel 4.23.x), and Garbage Collectors (Parallel GC vs. G1GC vs. ZGC).

The goal is a **consistent, repeatable, KISS test procedure** across 6 environments and 3 workloads (18 total runs) to support infrastructure and runtime upgrade decisions.

---

## Key Technical Notes & Decisions

**IMPORTANT: 80% Heap Setting (`-XX:MaxRAMPercentage=80.0`) with ZGC**
Keep the 80% heap setting unchanged across all runs (including G1 and ZGC):
- On a 10 GiB container, 80% heap (~8 GiB) leaves **~2 GiB of off-heap headroom** for Metaspace, thread stacks, direct buffers, and GC structures.
- In **JDK 25**, `-XX:+UseZGC` uses **Generational ZGC** by default, which requires significantly less memory overhead than legacy ZGC.
- Keeping `80%` across Parallel, G1, and ZGC ensures an apples-to-apples comparison. Only lower it (e.g., to `75%`) if Docker actually triggers an OOM-kill during the ZGC run (and if that happens, record that as a finding).

---

## 1. Environments Under Test (6 Configurations)

All runs take place on a **32 GiB host** with all co-located containers (Webapp, Nginx, ActiveMQ, MongoDB, Elasticsearch, and the 5.4 GiB Test Assimbly container) running normally as in production.

| Env ID | Server / Cloud | CPU Arch | Container RAM | JDK Version | Camel Version | GC Flag (80% Heap for all) | Purpose of Comparison |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **Env 1** | AWS ECS i8 (32 GiB) | x86_64 | 9.8 / 10 GiB | JDK 21 (GraalVM) | Camel 4.10.x LTS | `-XX:+UseParallelGC` | **Baseline** (Current Production) |
| **Env 2** | AWS ECS i8 (32 GiB) | x86_64 | 9.8 / 10 GiB | JDK 25 | Camel 4.23.x | `-XX:+UseParallelGC` | **Software Upgrade** (Env 2 vs Env 1) |
| **Env 3** | Scaleway Intel (32 GiB) | x86_64 | 10 GiB | JDK 25 | Camel 4.23.x | `-XX:+UseParallelGC` | **Cloud Hardware** (Env 3 vs Env 2) |
| **Env 4** | Scaleway ARM (32 GiB) | ARM64 | 10 GiB | JDK 25 | Camel 4.23.x | `-XX:+UseParallelGC` | **CPU Architecture** (Env 4 vs Env 3) |
| **Env 5** | Scaleway Intel (32 GiB) | x86_64 | 10 GiB | JDK 25 | Camel 4.23.x | `-XX:+UseG1GC` | **G1 Collector** (Env 5 vs Env 3) |
| **Env 6** | Scaleway Intel (32 GiB) | x86_64 | 10 GiB | JDK 25 | Camel 4.23.x | `-XX:+UseZGC` | **ZGC Collector** (Env 6 vs Env 3 & 5) |

---

## 2. Workloads (3 Tests per Environment)

All tests are triggered from an **external Apache JMeter server** (so JMeter never competes for CPU/RAM on the 32 GiB host) and run from a **cold container restart** (no warm-up pass) until completion:

- **Test 1 — Regression / Integration Suite:**
  - **Scope:** 1,500 regression/integration tests.
  - **Goal:** Verify functional stability and total execution time across JDK/Camel/CPU changes.
- **Test 2 — Heavy XML & EIP Flow:**
  - **Scope:** ~25 Camel routes using Splits and Transformations, calling itself multiple times with large XML payloads (`100 KB+`).
  - **Goal:** Stress CPU, XML parsing/serialization, memory allocation rate, and GC throughput.
- **Test 3 — Heavy Scripting Flow (Simple & Groovy):**
  - **Scope:** Camel flow heavily utilizing Simple language and Groovy scripts.
  - **Goal:** Stress script compilation, dynamic invocation, Metaspace, and classloading behavior.

---

## 3. Standard Execution Procedure (Checklist per Run)

Follow these exact 5 steps for **every single run** (`Env 1–6` × `Test 1–3` = 18 runs). Do not skip steps between tests.

### Step 1: Restart & Clean Check
- Restart the Assimbly **Production** container (`docker restart <assimbly-prod-container>`).
- Verify ActiveMQ has `0` pending messages in queues from previous runs.
- Verify co-located containers (Test runtime, Elastic, Mongo, ActiveMQ) are idle (`< 5%` CPU in Grafana).

### Step 2: Wait for the "Ready Gate" (Cold Start Baseline)
- Confirm all Assimbly routes (all ~25+ routes for the test) report **Started**.
- Watch Grafana until the Assimbly Production container CPU settles to **idle (`< 5%`)**.

### Step 3: Connect VisualVM & Record Pre-Test Baseline
- Reconnect VisualVM to the freshly started JVM.
- Note **Idle Used Heap (GiB)** and **Idle Loaded Classes** count before starting JMeter.

### Step 4: Execute the Test from External JMeter
- Note the **Start Time** (`HH:MM:SS`) so you look at the exact time window in Grafana.
- Start the JMeter test plan on the external server and wait until all requests finish.
- Do **not** interact with VisualVM (e.g., no heap dumps or manual GC) while JMeter is running.

### Step 5: Record Metrics Immediately Upon Completion
- **JMeter:** Record **Total Time (seconds)** and confirm **Error % (`0%`)**.
- **Grafana (Container level):** Record **Max Container Memory (GiB)** and **Max Container CPU (%)** during the test window.
- **VisualVM (JVM level):**
  - Record **Max Used Heap (GiB)** reached during the test.
  - Record **Peak Loaded Classes** at the end of the test.
  - Wait 30 seconds after test completion, click **"Perform GC"** once in VisualVM, and record **Post-GC Used Heap (GiB)** (to verify memory is released cleanly).

---

## 4. How to Read the Results (Decision Guide)

1. **Throughput Winner:** Lowest **JMeter Duration (sec)** on Test 2 (XML) and Test 3 (Groovy/Simple).
2. **Container Safety:** **Grafana Max Container RAM (GiB)** stays safely below `9.5 GiB` (no risk of Docker OOM kill at `9.8/10 GiB`).
3. **Classloading Health (Test 3 - Groovy):** Look at `VisualVM Peak Classes - VisualVM Idle Classes`. A small initial jump that plateaus is normal; a huge jump or failure of **Post-GC Heap** to drop back near baseline indicates a script/route memory retention issue.
4. **GC Choice (Env 3 vs Env 5 vs Env 6):**
   - **Parallel GC** usually wins raw batch throughput (shortest total duration) with lowest container RAM overhead.
   - **G1GC / ZGC** reduce pause spikes, though ZGC may show higher average **Grafana Container CPU** and **Container RAM**.
