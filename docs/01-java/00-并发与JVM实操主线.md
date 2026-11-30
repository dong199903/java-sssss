# 并发与 JVM 实操主线

[← Java 知识点集合](README.md) | [18 并发实操](18-concurrency-lab/README.md) | [19 JVM 排查](19-jvm-troubleshoot/README.md)

> **这条线只回答一个问题：线上出事了，你怎么知道是它。**
>
> 01-17 是知识点速览，回答「是什么」。这条线是实操，回答「怎么证明」。
> 全部结论都有跑出来的输出，不靠背。

---

## 为什么单独拉一条线

这三块内容（锁、线程池、JVM）有个共同的尴尬：**它们是 JDK 内部机制，你写不写都在生效，所以永远没有「练手感」的机会。**

- 写业务代码永远不会手动 `synchronized` 升级锁
- 永远不会自己实现 AQS 子类
- 永远不会主动触发 Full GC 去做实验

结果就是：概念都听过，一到「你怎么排查」就只剩背答案。

这条线的解法是**造事故** —— 每个机制都写一个能把它打坏的程序，然后现场抓证据。学完你能说出具体数字，而不是「大概是内存不够」。

---

## 七个实验，按依赖排序

```
阶段一 · 并发（18 篇）
  ① 锁升级 ──────────────┐  无依赖
  ② 线程池链路 ────────┐ │  无依赖
  ③ AQS ─────────────┐│ │  建议在 ② 之后（排队概念复用）
  ④ 线程池 × JVM ───┐ ││ │  需要 ① ②
                     │ ││ │
阶段二 · JVM 排查（19 篇）  │ ││ │
  ⑤ JVM 四件事 ──────┴─┴┴─┘  读为主，是 ⑥⑦⑧ 的词典
  ⑥ CPU 打满
  ⑦ 内存泄漏
  ⑧ 接口变慢 ────────── 需要 ③④ 的锁与线程知识
```

| # | 实验 | 文件 | 依赖 | 核心产出 |
|---|---|---|---|---|
| ① | 锁升级 | `LockUpgradeDemo` | 无 | Mark Word 低 3 位怎么变 |
| ② | 线程池链路 | `ThreadPoolDemo` | 无 | 「先入队再扩容」的铁证 |
| ③ | AQS | `AqsMutexDemo` | ② | 只写两个方法的锁 |
| ④ | 线程池 × JVM | `ThreadStackOom`、`ThreadLocalLeak` | ①② | 栈在堆外、泄漏的持有者是谁 |
| ⑤ | JVM 四件事 | 无代码，读 19 篇第一部分 | 无 | 分区 / 分配 / Full GC / OOM 定位 |
| ⑥ | CPU 打满 | `CpuHang` | ⑤ | `jstack` 的 `cpu=` 排序法 |
| ⑦ | 内存泄漏 | `MemoryLeak` | ⑤ | 「GC 后能否回落」判定法 |
| ⑧ | 接口变慢 | `SlowApi` | ③④⑤ | 五种慢的区分表 |

---

## 这条线里七个反直觉点

如果只记七个结论，记这七个。它们全是我跑出来的，不是看来的。

**1. 线程池不是「core 满了就扩容」，而是「core 满了先进队列」**
任务 3、4 进来时 `poolSize` 停在 2 不动，只有 `queueSize` 从 1 涨到 2。队列满了才扩到 max。**答错这一条，整道线程池题就是背的。**

**2. `jstack` 每个线程头部的 `cpu=` 就是累计 CPU 时间**
`"hot-loop" cpu=22565.84ms elapsed=23.68s` —— 一眼算出 95%。不用 top、不用换算 tid。

**3. 栈在堆外，`-Xmx` 管不着它**
堆只用 13MB，进程 RSS 已经 291MB，创建到第 4066 个线程报 `unable to create native thread`。**看到这个错先去查线程数，别加堆。**

**4. 栈是惰性提交的：32GB 预留，实际只占 291MB**
`线程数 × Xss` 是虚拟内存上限，不是物理占用。所以「线程数 × 1MB 超过物理内存就一定会炸」是错的，先炸的往往是 OS 线程名额。

**5. 「内存泄漏」的判定标准不是「used 高」，是「Full GC 后不回落」**
实测 Full GC 全力回收只收回 0~3MB，总量一路涨到 OOM。回落的就不是泄漏。

**6. dump 文件比堆还大**
512MB 堆 → 557MB hprof。线上 8G 堆要先摘流量，不是点一下就完事。

**7. `ThreadLocal` 泄漏的锅不在 `ThreadLocal`，在「线程活得太久」**
线程池 4 个线程各存 8MB，Full GC 收不掉；线程池一关，36MB 立刻回来。**这是唯一能证明「持有者是线程」的实验。**

---

## 每节的验收标准

学完一节的标志不是「看完了」，是**不看笔记能答出下面这一条**。答不出就重跑一遍。

| 实验 | 必须能说出 | 常见错误答案（说明还没懂） |
|---|---|---|
| ① 锁升级 | 三级各换了什么，以及为什么不可降级 | 「无锁→偏向→轻量→重量，靠 CAS」 |
| ② 线程池 | 五步顺序，特别是第 3 步入队 | 「core 满了扩到 max」 |
| ③ AQS | 子类只写 `tryAcquire`/`tryRelease`，排队阻塞唤醒由 AQS 包办 | 「AQS 就是一个 CLH 队列」 |
| ④ 线程池×JVM | 栈在堆外 + ThreadLocal 的 value 活多久 | 「线程多就要多给 `-Xmx`」 |
| ⑤ JVM 四件事 | Full GC 的 4 种常见触发 | 「内存不够了就 Full GC」 |
| ⑥ CPU 打满 | `jstack` 里怎么找热点线程 | 「top 看到 100% 就重启」 |
| ⑦ 内存泄漏 | 「Full GC 后能否回落」+ 三步定位 | 「used 一直涨就是泄漏」 |
| ⑧ 接口变慢 | 先分「算得慢」还是「等得慢」 | 「先加机器」 |

---

## 必须分清的两个 OOM

这是整条线最有价值的一个交叉点，面试常拿来分辨「背过」和「做过」。

| | `Java heap space` | `unable to create new native thread` |
|---|---|---|
| 缺什么 | **堆内存** | 堆外栈内存 + OS 线程名额 |
| 参数相关 | `-Xmx` | `-Xss`、`ulimit -u`、`pids.max` |
| 现场特征 | 堆使用率接近 100%，Full GC 频繁 | 堆很空，线程数异常高 |
| 怎么查 | `jstat` + `class_histogram` + dump | `jstack \| grep -c '^"'` 数线程 |
| 怎么修 | 治泄漏 / 调大堆 | 查线程泄漏 / 收小线程池 / 调小 `-Xss` |

一句话：**看到 `heap space` 想堆，看到 `native thread` 想线程数，两者互不相干。**

---

## 建议节奏

七个实验，按半天一个排：

| 时间 | 内容 | 交付 |
|---|---|---|
| 第 1 天上午 | ①② 跑通，改参数再跑（练习 1、6） | 能预测 task 几被拒绝 |
| 第 1 天下午 | ③④ 跑通，做练习 7（`TL.remove()` 验证） | 能画出 AQS 队列长度变化 |
| 第 2 天上午 | ⑤ 读完 19 篇第一部分，不跑代码 | 能背 Full GC 触发条件 |
| 第 2 天下午 | ⑥⑦ 跑通，走一遍 MAT 的 Path to GC Roots | 能讲出 dump 三步法 |
| 第 3 天上午 | ⑧ 跑通，对照「五种慢」表 | 能给出现场判断结论 |
| 第 3 天下午 | **合上笔记，白板画三条排查路径** | 画不出来就回到对应节 |

三天够了。慢一点五天也可以，但**不要只读不跑** —— 这条线的全部价值在输出里。

---

## 学完的验收标准

不看任何文档，能做到这三件事：

1. **白板画出**「CPU 100% / 内存泄漏 / 接口变慢」三条排查路径，每条至少三步，每步说出用哪个命令、看哪个字段。
2. **说出 6 个具体数字**：线程池第几个任务进队列、`hot-loop` 的 CPU 占比、Full GC 收回了几 MB、dump 与堆的大小比、`ThreadLocal` 泄漏几 MB、8 线程抢锁的 P99 涨到多少。
3. **解释为什么**：为什么先入队不先扩容、为什么锁不降级、为什么 `tryRelease` 不用 CAS、为什么线程堵住会推高内存。

做到这三条，这块内容在任何面试里都是「真做过」的水平。

---

## 命令速查

```bash
# ── 线程 ──
jcmd <pid> Thread.print                     # 线程快照（= jstack）
jcmd <pid> Thread.print | grep -c '^"'      # 当前线程数
jcmd <pid> Thread.print | grep -c BLOCKED   # 有多少线程在等锁
jstack <pid> | grep -A 20 <nid>             # 按十六进制 nid 定位线程

# ── CPU ──
top -Hp <pid>                               # Linux：哪个线程吃 CPU
printf '%x\n' <tid>                         # 十进制 TID → 十六进制 nid
jcmd <pid> JFR.start duration=8s filename=/tmp/cpu.jfr settings=profile
jfr print --events jdk.ExecutionSample --stack-depth 1 /tmp/cpu.jfr \
  | grep -E "line:" | sort | uniq -c | sort -nr | head

# ── 内存 ──
jcmd <pid> GC.heap_info                     # 各代使用量
jstat -gcutil <pid> 1000 10                 # O 列老年代 / FGC 次数 / FGCT 耗时
jcmd <pid> GC.run                           # 强制 Full GC
jcmd <pid> GC.class_histogram | head -10    # 谁占内存最多（不用 dump）
jcmd <pid> GC.heap_dump /tmp/x.hprof        # 抓 dump（STW）
jcmd <pid> GC.class_histogram -all          # 含所有对象，更慢

# ── 启动参数 ──
-Xmx512m -Xss1m                             # 堆 / 单线程栈
-XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=/data/dump/
-XX:MaxMetaspaceSize=256m -XX:MaxDirectMemorySize=256m
```
