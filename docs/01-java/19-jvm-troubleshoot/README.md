# 19 JVM 排查实操：四件事 + 三个必问场景

[← 18 并发实操](../18-concurrency-lab/README.md) | [实操主线](../00-并发与JVM实操主线.md) | [Java 集合](../README.md)

> 这一篇对应两张图的同一条线：**WEEK 1 的知识地图**（内存分区 / 对象分配 / Full GC / OOM 定位）+ **实战的三个出镜率极高场景**（CPU 100% / 内存泄漏 / 接口变慢）。
> 不是背结论，每个场景都有可运行的 Demo 和真实抓到的现场数据。

代码在 [`code/`](code/)，JDK 17 直接 `java Xxx.java` 跑。

---

# 第一部分：四件事（知识底座）

## 1.1 内存分区 —— 「各放什么」

| 区域 | 放什么 | 线程私有 | 会 OOM 吗 | 关键参数 |
|---|---|---|---|---|
| **程序计数器** | 当前字节码行号 | ✅ | ❌ 唯一不会 OOM | — |
| **虚拟机栈** | 栈帧（局部变量表、操作数栈、动态链接、返回地址） | ✅ | ✅ `StackOverflowError` / OOM | `-Xss` |
| **本地方法栈** | native 方法栈帧 | ✅ | ✅ | `-Xss` |
| **堆** | 对象实例、数组、字符串常量池（JDK7 起） | ❌ | ✅ `OutOfMemoryError: Java heap space` | `-Xms -Xmx` |
| **方法区 / Metaspace** | 类元信息、运行时常量池、静态变量（JDK7 起静态变量搬到堆） | ❌ | ✅ `Metaspace` | `-XX:MaxMetaspaceSize` |
| **直接内存** | NIO `DirectByteBuffer` | ❌ | ✅ `Direct buffer memory` | `-XX:MaxDirectMemorySize` |

**三个容易答错的点**：

1. **字符串常量池在堆里**（JDK7 从方法区搬过来的）。所以 `new String("a").intern()` 返回的是堆里的引用。
2. **Metaspace 不在堆里**，在本地内存。堆只用了 500MB 但 RSS 是 3G，可能就是 Metaspace 或直接内存。`-XX:MaxMetaspaceSize` 不设默认无限 → 类加载泄漏（动态代理、CGLIB、热部署）会把机器吃光。
3. **直接内存不归 GC 直接管**，靠 `DirectByteBuffer` 的 `Cleaner`（虚引用）在 GC 时释放。所以堆内存看着正常，进程却被 OOM Killer 杀掉 —— 典型现象。

## 1.2 对象怎么分配

一次 `new` 的完整路径：

```
new Object()
  ↓ ① 逃逸分析：对象没逃出方法？
     → 标量替换：把对象拆成字段，直接放栈上，根本不 new（-XX:+EliminateAllocations，默认开）
  ↓ ② 逃不出去也逃不出线程？
     → 栈上分配（HotSpot 实际靠标量替换实现，不是真的在栈上放对象）
  ↓ ③ 正常走堆：TLAB
     → 每个线程在 Eden 预划一小块（约 1% Eden），指针碰撞分配，不需要 CAS
  ↓ ④ 对象太大？
     → 直接进老年代（-XX:PretenureSizeThreshold，G1 下是 Humongous：> Region 一半）
  ↓ ⑤ 在 Eden 分配，Eden 满 → Minor GC
     → 活下来的进 Survivor（复制算法），年龄 +1
  ↓ ⑥ 什么时候进老年代？
     - 年龄达到 -XX:MaxTenuringThreshold（默认 15，G1 动态调整）
     - 动态年龄判定：Survivor 中同年龄对象总和 > Survivor 一半 → 该年龄及以上全部晋升
     - 大对象直接进
     - Survivor 放不下（分配担保）
```

**TLAB 解决什么问题**：多线程同时 new，如果都改 Eden 的分配指针，就要 CAS 抢。TLAB 让每个线程在自己的小块里分配，指针碰撞无锁。TLAB 用完才去 Eden 抢新的。

**为什么大对象直接进老年代**：大对象在 Eden 和 Survivor 之间来回复制成本太高（复制算法要搬运）。而不设 `PretenureSizeThreshold` 时，G1 用 Humongous Region 处理。

## 1.3 什么情况触发 Full GC

这是面试高频，答「内存不够了」只能算 30 分。

| # | 触发原因 | 现象 / 关键词 |
|---|---|---|
| 1 | **老年代空间不足**（晋升失败） | `promotion failed`（CMS 日志）|
| 2 | **大对象放不下** | 申请连续空间失败 |
| 3 | **Metaspace 扩容到上限** | `Metaspace` OOM |
| 4 | **显式调用** `System.gc()` | 被 `-XX:+DisableExplicitGC` 拦掉 |
| 5 | **CMS concurrent mode failure** | 并发回收跟不上分配速度，退化成串行 Full GC |
| 6 | **G1 evacuation failure / to-space exhausted** | 要复制的对象没地方放 |
| 7 | **分配担保失败**（JDK6 后默认不检查） | 历史考点 |
| 8 | **G1 Humongous 分配** | 大对象 Region 不够时触发并发周期 |

**怎么判断线上正在频繁 Full GC**：

```bash
jstat -gcutil <pid> 1000 10
# 看 FGC 列（Full GC 次数）和 FGCT（总耗时），1 秒内涨了 1 次就是频繁
# 看 O 列（老年代使用率），Full GC 后从 95% 掉到 40% → 正常回收
#                                       掉不下来 → 泄漏或大对象常驻
```

**Full GC 有多贵**：Demo 里堆 512MB，一次 `System.gc()` 停了 ~80ms。线上 8G 堆 + 存活对象多，一次 Full GC 秒级，QPS 高的接口直接超时 —— 这就是「接口突然变慢」的第一嫌疑人。

## 1.4 线上 OOM 怎么定位（三步法）

对应第二张图的卡片：**拿到一个 dump → 看占用最大的对象 → 顺藤摸瓜到业务代码**

### 第一步：拿到 dump

```bash
# 方式 A：提前埋好，OOM 瞬间自动 dump（必须提前加，事后加不了）
-XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=/data/dump/

# 方式 B：活进程手动抓（会 STW，慎用）
jcmd <pid> GC.heap_dump /tmp/oom.hprof
jmap -dump:format=b,file=/tmp/oom.hprof <pid>
```

实测量级：**512MB 的堆 → dump 文件 532MB，耗时 0.6 秒**。
换算到线上 8G 堆：磁盘要预留 8G+，dump 期间 STW 数秒 → **必须摘流量或轮流重启**。

### 第二步：看占用最大的对象

不想下载 MAT 时，先用命令行粗看（**不需要 dump 文件，活进程直接看**）：

```bash
jcmd <pid> GC.class_histogram | head -10
```

实测输出（泄漏 demo 跑到 480MB 时）：

```
 num     #instances         #bytes  class name
   1:        475978      479509008  [B                       ← byte[] 占了 479MB
   2:        465448       14894336  java.util.HashMap$Node  ← Map 节点 46 万个
   3:        460129       11043096  java.lang.Long          ← key 是 Long
   4:           347        4257520  [Ljava.util.HashMap$Node;
```

三行就能读出结论：**`HashMap<Long, byte[]>`，46 万个 entry，每个 1KB**。
`#instances` 里 `[B` 与 `HashMap$Node` 数量接近 1:1，这个比例就是「Map 持有数组」的铁证。

### 第三步：顺藤摸瓜到业务代码

命令行到此为止，到**谁引用它**必须用 MAT（Eclipse Memory Analyzer）：

1. 打开 dump → **Leak Suspects** 报告（自动算出哪个对象 retain 了最多内存）
2. 或看 **Dominator Tree**（支配树），按 **Retained Size** 排序 —— 注意是 Retained 不是 Shallow，一个 `HashMap` 的 shallow size 只有几十字节，但 retained 是整个 480MB
3. 右键可疑对象 → **Path to GC Roots** → 排除弱引用/软引用 → 找到 `static final Map CACHE`
4. 到这里就定位到业务类了

**为什么必须排除弱引用**：正常对象也有一条经过 `WeakReference` 的路径，不排除会被误导。

---

# 第二部分：三个场景实操

## 2.1 CPU 飙到 100%

**Demo**：[`CpuHang.java`](code/CpuHang.java) —— 4 个线程，其中 `hot-loop` 死循环空转

```bash
cd code && java CpuHang.java
```

### 关键发现：`jstack` 输出里每个线程头部的 `cpu=` 就是累计 CPU 时间

实测（进程跑了 23.68 秒时抓的）：

```
"hot-loop" #16 prio=5 os_prio=31 cpu=22565.84ms elapsed=23.68s nid=0x8303 runnable
   java.lang.Thread.State: RUNNABLE
	at CpuHang.lambda$main$2(CpuHang.java:41)     ← 精确到行

"main-worker" #17 ... cpu=0.25ms elapsed=23.68s
   java.lang.Thread.State: TIMED_WAITING (sleeping)
```

**`cpu=22565.84ms` / `elapsed=23.68s` = 95%**，其余线程 `cpu=0.25ms`（≈0%）。
这一条就足够定位了，**根本不需要 top** —— 这是很多人不知道的技巧。

### 第二条路：JFR 拿方法级热点（JDK 11+ 内置，跨平台）

`top -Hp` 只有 Linux 有，macOS 上 `ps -M` 又不显示线程 ID。用 JFR 一步到位：

```bash
jcmd <pid> JFR.start duration=8s filename=/tmp/cpu.jfr settings=profile
jfr print --events jdk.ExecutionSample --stack-depth 1 /tmp/cpu.jfr \
  | grep -E "line:" | sed 's/^ *//' | sort | uniq -c | sort -nr | head -5
```

实测：

```
697 个采样中：
 658  CpuHang.lambda$main$2() line: 40      ← 94.4%
  39  CpuHang.lambda$main$2() line: 41
```

94.4% 的采样落在同一行，这就是 CPU 火焰图的原始数据。

### Linux 上的经典路径（面试要能背）

```bash
top -Hp <pid>                      # ① 找到吃 CPU 的线程，记下十进制 TID
printf '%x\n' <TID>                # ② 转十六进制 = nid
jstack <pid> | grep -A 20 <nid>    # ③ 定位到代码行
```

三步的关键在第 ②步：`jstack` 里的 `nid=0x8303` 是十六进制，`top` 给的是十进制，必须转换。

### 一句话结论

> CPU 100% = 有个线程在**持续占着 CPU 不让**。要么是死循环/正则回溯/大循环，要么是频繁 GC（这时 jstack 里看不到热点，因为 CPU 在 GC 线程上，要看 GC 日志）。

---

## 2.2 内存泄漏怎么找

**Demo**：[`MemoryLeak.java`](code/MemoryLeak.java) —— 静态 `HashMap` 只 put 不 remove

```bash
cd code && java -Xmx512m -XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=/tmp/leak.hprof MemoryLeak.java
```

### 判定口诀：**Full GC 之后能不能回落**

这是区分「占得多」和「泄漏」的唯一标准。实测输出：

```
entry=20000    used=  25MB  CACHE.size=20000
entry=40000    used=  46MB → GC后=  46MB  收回 0MB   ★ 收不掉 → 泄漏特征
entry=60000    used=  68MB  CACHE.size=60000
entry=80000    used=  90MB → GC后=  89MB  收回 1MB   ★ 收不掉 → 泄漏特征
entry=100000   used= 112MB  CACHE.size=100000
entry=120000   used= 134MB → GC后= 131MB  收回 3MB   ★ 收不掉 → 泄漏特征
entry=140000   used= 154MB  CACHE.size=140000
entry=160000   used= 176MB → GC后= 173MB  收回 3MB   ★ 收不掉 → 泄漏特征
```

**Full GC 全力回收也只能收回 0~3MB，而总量一路涨到 OOM。**
原因：对象被 `static final Map` 强引用着，**从 GC Roots 可达 → 标记阶段就被判定为存活 → 永远回收不掉**。

对比「占得多但不是泄漏」：正常业务用完的大对象，Full GC 后 used 会明显掉下来（比如从 400MB 掉到 80MB）。

### 然后走三步法

```bash
jcmd <pid> GC.class_histogram | head -8
```

实测（480MB 时）：`[B` 475978 个 / 479MB、`HashMap$Node` 465448 个、`Long` 460129 个 → 直指 `HashMap<Long, byte[]>`。

### OOM 与 dump

```
java.lang.OutOfMemoryError: Java heap space
Heap dump file created [557578072 bytes in 0.616 secs]
```

512MB 堆 → 557MB dump 文件 / 0.6 秒。**hprof 文件比堆还能大**，因为包含类元信息和未压缩的对象图。

### 线上 dump 太大怎么办（加分项）

| 手段 | 代价 | 适用 |
|---|---|---|
| `jcmd GC.class_histogram` | 一次 STW，秒级 | 先粗看方向，不用 dump |
| `jmap -histo:live` | 触发一次 Full GC | 同上 |
| `jcmd GC.heap_dump` | STW 数秒～数十秒 + 磁盘 = 堆大小 | 确定泄漏后再抓 |
| JFR + `jdk.OldObjectSample` | 几乎无开销 | 长时间观察哪个对象在累积（`path-to-gc-roots=true`）|

**JFR 的 OldObjectSample 是最被低估的手段**：它直接告诉你「哪类对象一直没被回收、它从哪分配的」，效果接近 MAT 的 Path to GC Roots，但不用停机、不用几个 G 的磁盘。

---

## 2.3 接口突然变慢

**Demo**：[`SlowApi.java`](code/SlowApi.java) —— 8 个 Tomcat 工作线程抢同一把锁，锁内 sleep 1s

```bash
cd code && java SlowApi.java
```

### 实测输出

```
请求#1   完成  RT=1005ms          ← 第一个：正常
进度 1/60   当前 BLOCKED 线程数 = 7
请求#8   完成  RT=2008ms          ← 排队
请求#7   完成  RT=3010ms
...
请求#54  完成  RT=60208ms         ← 第 54 个：60 秒
全部完成，总耗时 = 62138ms
结论：不是 CPU 问题、不是 GC 问题，是【锁把并发串行化了】
```

**单次耗时一直是 1 秒，P99 却涨到 60 秒** —— 这是「变慢」最迷惑人的形态：你的监控里单次调用耗时没变，但用户感知极差。

### jstack 现场（决定性证据）

```
BLOCKED 线程数: 7

"http-nio-2" #15 ... cpu=0.28ms elapsed=12.88s nid=0xa103 waiting for monitor entry
   java.lang.Thread.State: BLOCKED (on object monitor)
	at SlowApi.handle(SlowApi.java:67)
	- waiting to lock <0x0000007011c64e28> (a java.lang.Object)   ← 7 个线程等的是同一个地址
```

**`waiting to lock <同一个地址>` 出现 7 次**，就是锁竞争的铁证。
注意 `cpu=0.28ms` —— CPU 几乎为 0，**说明慢不是算得慢，是在排队**。

### 五种慢的区分表（这张表最实用）

| 现象 | 线程状态 | 线程栈顶 | CPU | 判断 |
|---|---|---|---|---|
| **CPU 打满** | `RUNNABLE` | 业务代码 | 高 | 死循环 / 正则回溯 / 大计算 |
| **锁竞争** | 大量 `BLOCKED (on object monitor)` | `synchronized` 那一行 | 低 | 同一把锁地址出现多次 |
| **下游慢** | 大量 `WAITING` / `TIMED_WAITING` | `socketRead0` / `Netty` / `HttpClient` | 低 | 在等网络 IO，查下游 |
| **GC 停顿** | 无明显异常线程 | — | 高（GC 线程） | `jstat` 看 FGCT 飙升 |
| **线程池耗尽** | 队列堆积，`RejectedExecution` | — | 正常 | 提交线程阻塞在队列 offer |
| **数据库慢查询** | `WAITING` on socket | JDBC `socketRead` | 低 | 慢日志 + `SHOW PROCESSLIST` |

### 修复方向

1. **缩小锁粒度**：锁内只留必要的临界区，DB / RPC 调用移到锁外
2. **用读写锁/分段锁**：读多写少用 `ReentrantReadWriteLock`，或 `ConcurrentHashMap`
3. **无锁化**：改造成 CAS + 幂等，或用不可变对象
4. **能不加锁就别加**：本地缓存的 `HashMap` 换成 `Caffeine`，用 `computeIfAbsent` 保证单次加载

---

# 第三部分：面试怎么说

图里那句「不是背结论，是能说出你在哪个现场用过哪一条」，落到话术就是：

**问：线上 CPU 100% 怎么排查？**
> 先 `top -Hp` 找到吃 CPU 的线程转成十六进制，去 `jstack` 里搜 `nid`。但更快的办法是 jstack 每个线程头上有 `cpu=` 累计时间，直接看哪个线程的 `cpu` 接近 `elapsed` 就是它。我在 demo 里跑过：一个 `x++` 死循环线程 23 秒烧了 22.5 秒 CPU，栈顶精确指到那一行。如果 jstack 里所有线程 CPU 都不高但进程整体 CPU 高，那是 GC 线程在烧，要去看 GC 日志。

**问：内存泄漏怎么定位？**
> 先强制 Full GC 看 used 是否回落 —— 回落的不是泄漏。确认不回落再 `GC.class_histogram` 看谁占得多，最后用 MAT 的 Dominator Tree 按 retained size 排序，Path to GC Roots 排除弱引用找到持有者。我实测过 512MB 堆的 dump 是 557MB、耗时 0.6 秒，所以线上要先摘流量。

**问：接口突然变慢，你怎么查？**
> 先区分是「算得慢」还是「等得慢」。`jstack` 抓三份，如果大面积 `BLOCKED (on object monitor)` 且 `waiting to lock` 是同一个地址，就是锁竞争；如果大面积 `WAITING` 且栈顶在 `socketRead0`，就是下游慢；如果线程都正常但 GC 次数飙升，是 GC 停顿。我做过一个实验：8 个线程抢一把锁、锁内 1 秒，P99 从 1 秒涨到 60 秒，而 jstack 里每个线程的 `cpu=0.28ms` —— CPU 几乎为 0，纯粹在排队。

---

# 练习

1. `CpuHang` 里加一个**正则回溯**线程（`"a".repeat(30)` 匹配 `(a+)+b`），用 JFR 确认热点在 `Pattern` 内部而不是你的代码 —— 这是「CPU 高但业务代码没问题」的真实形态。
2. `MemoryLeak` 改成 `ThreadLocal<byte[]>` 不 remove，在**线程池**里跑，观察泄漏速度与线程池大小成正比（`ThreadLocal` 泄漏只发生在池化线程上）。
3. `MemoryLeak` 加 `-XX:+HeapDumpOnOutOfMemoryError`，用 MAT 打开 dump，走一遍 Dominator Tree → Path to GC Roots。
4. `SlowApi` 里把 `synchronized` 挪到 `sleep` 外面，对比总耗时是否从 62 秒回到 8 秒。
5. 给 `SlowApi` 加一个 `CountDownLatch` 版本：所有线程等同一个 latch，`jstack` 会显示 `WAITING (parking)` 而不是 `BLOCKED` —— 理解 park 和 monitor 的区别（接第 18 篇 AQS）。
6. 用 `jstat -gcutil <pid> 1000` 观察 `MemoryLeak` 的 `O` 列和 `FGC` 列变化，把数字和「Full GC 频繁」的告警阈值对上。

# 对应题目

- JVM 内存分哪几块？哪些会 OOM？Metaspace 和永久代有什么区别？
- 对象创建的过程？TLAB 是干什么的？为什么大对象直接进老年代？
- 什么时候触发 Full GC？CMS 的 promotion failed 和 concurrent mode failure 区别？
- Minor GC 和 Full GC 的触发条件、回收算法分别是什么？
- 线上 OOM 怎么排查？没有 MAT 怎么办？
- dump 文件比堆还大是为什么？线上堆 8G 怎么做 dump？
- CPU 100% 的排查步骤？jstack 里 nid 为什么是十六进制？
- 内存泄漏和内存溢出的区别？怎么证明是泄漏？
- 接口突然变慢，怎么区分 GC 问题、锁问题、下游问题？
- `jstat` 的各个列分别代表什么？怎么判断 Full GC 是否频繁？
