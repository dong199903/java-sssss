# 18 并发三件套实操：锁升级 / 线程池 / AQS（含与 JVM 的交界）

[← 17 同步工具](../17-sync-tools/README.md) | [实操主线](../00-并发与JVM实操主线.md) | [下一站：19 JVM 排查 →](../19-jvm-troubleshoot/README.md)

> 这一篇不是八股，是**五个可运行的实验**。每个结论都有实测输出。
> 代码在 [`code/`](code/)，单文件无依赖，JDK 17 直接 `java XxxDemo.java` 跑。

- 01 锁升级 · `LockUpgradeDemo`
- 02 线程池七大参数 · `ThreadPoolDemo`
- 03 AQS · `AqsMutexDemo`
- 04 线程池 × JVM 的交界 · `ThreadStackOom`、`ThreadLocalLeak`

前三个实验的共同点：都是「业务 code 里遇不到，但面试必问」的东西。原因很简单 —— 它们是 JDK 内部机制，你写不写都在生效，所以没有「练手感」的机会，只能靠**造场景 + 看现象**来理解。

---

## 01 锁升级 · LockUpgradeDemo

```bash
cd code && java -XX:-UseCompressedOops LockUpgradeDemo.java
```

必须关压缩指针，否则对象头宽度不对、偏移算不准。

### 前置：Mark Word 低 3 位就是锁状态

| 低 3 位 | 状态 | 里面存什么 |
|---|---|---|
| `001` | 无锁 | hashcode + 分代年龄 |
| `101` | 偏向锁 | 偏向的线程 ID（JDK 15+ 废弃禁用） |
| `000` | 轻量级锁 | 指向栈上 Lock Record 的指针 |
| `010` | 重量级锁 | 指向 ObjectMonitor（os mutex）的指针 |

Demo 用 `Unsafe.getLong(obj, 0L)` 直接读对象头，不猜、不背。

### 实测输出（JDK 17.0.18）

```
刚创建              低3位=001  →  无锁
单线程持有锁中       低3位=000  →  轻量级锁   ← 101 没出现，偏向锁已禁用
释放后              低3位=001  →  无锁
t2 线程状态 = BLOCKED          ← 被 OS 挂起，不占 CPU
竞争激烈时           低3位=010  →  重量级锁
```

### 每一级换的是什么

- **无锁 → 偏向**：只有一个线程反复拿锁。Mark Word 记住线程 ID，后续进入连 CAS 都省了，代价 ≈ 0。
- **偏向 → 轻量级**：出现第二个线程。改为 **CAS 自旋**在用户态空转等，不惊动内核，快；但竞争越久，空转烧的 CPU 越多。
- **轻量级 → 重量级**：自旋超阈值 / 第三个线程来。挂起线程交给 **OS 互斥量**，慢（要陷入内核、要上下文切换），但阻塞的线程彻底不占 CPU。

一句话：**升级方向是「省 CPU → 省等待」的权衡，而且不可逆**（不会降级，只有 GC 的 safepoint 才会把重量级状态抹掉）。

### 为什么业务 code 遇不到

`synchronized` 的升级全在 JVM 内部自动发生，业务只写一行 `synchronized(obj)`。你能「感知」到锁的场景只有两种：**死锁**、**长临界区拖垮线程池** —— 这时 `jstack` 里看到的 `BLOCKED` 就是重量级锁。

---

## 02 线程池七大参数 · ThreadPoolDemo

```bash
cd code && java ThreadPoolDemo.java
```

### 七大参数

```java
new ThreadPoolExecutor(
    2,                            // ① corePoolSize      常驻线程数
    4,                            // ② maximumPoolSize   线程上限
    30, TimeUnit.SECONDS,         // ③ keepAliveTime ④ unit  非核心线程空闲存活时间
    new ArrayBlockingQueue<>(2),  // ⑤ workQueue（必须有界！）
    new NamedFactory(),           // ⑥ threadFactory     线程命名，排查问题靠它
    new AbortPolicy()             // ⑦ handler           拒绝策略
);
```

### 实测输出（core=2, max=4, queue=2，提交 10 个任务）

```
task1   poolSize=1 queue=0   ★ 创建核心线程
task2   poolSize=2 queue=0   ★ 创建核心线程
task3   poolSize=2 queue=1   ★ 核心满了 → 进队列   ←← 最多人答错的一步
task4   poolSize=2 queue=2   ★ 核心满了 → 进队列
task5   poolSize=3 queue=2   ★ 队列满了 → 才扩到 max
task6   poolSize=4 queue=2   ★ 队列满了 → 扩到 max
task7~10                     ✗ 池满 + 队列满 → AbortPolicy 抛 RejectedExecutionException
```

### 反直觉核心

```
错误认知：core 满 → 扩到 max → 再入队
真实顺序：core 满 → 先入队 → 队列满 → 才扩 max → 再满 → 拒绝
```

**为什么这么设计**：创建线程是昂贵操作（要申请栈、要内核调度），队列是廉价缓冲区。能先缓冲就先缓冲，让已有线程消化掉，实在堆不下了才加人。

### 第二个考点：Executors 为什么被禁

Demo 里的对照实验：`LinkedBlockingQueue`（容量 Integer.MAX_VALUE）+ 提交 1000 个任务 →

```
poolSize=2（max=100 永远用不上）  queueSize=998
```

无界队列 → 永远轮不到扩容和拒绝 → 任务无限堆积 → OOM。这就是《阿里 Java 开发手册》强制「线程池不许用 Executors 创建」的原因。

### 拒绝策略

| 策略 | 行为 | 适合 |
|---|---|---|
| AbortPolicy（默认） | 抛 `RejectedExecutionException` | 想立刻感知过载 |
| CallerRunsPolicy | 提交任务的线程自己跑 | 天然背压（如写 MQ 的线程） |
| DiscardPolicy | 静默丢弃 | 可丢的任务（埋点） |
| DiscardOldestPolicy | 丢队列头最老的 | 只要最新数据 |

### 一条链路速记（面试现场直接画这个）

```
① 任务提交        先看核心线程
      ↓
② 有空位就执行     核心线程直接跑
      ↓
③ 满了进队列       排队等空位        ← 关键：先排队，不扩容
      ↓
④ 队列满，开到最大  临时扩线程
      ↓
⑤ 还装不下        走拒绝策略
```

**再补一句：`CallerRunsPolicy` 是唯一「不丢任务」的拒绝策略** —— 它把任务扔回提交线程（调用方）自己执行，既没丢，又天然形成背压：提交变慢 → 生产端自然减速。另外三种要么抛异常、要么静默丢弃。

代价要说清：它会把任务**扔回 Tomcat 工作线程或 MQ 消费线程**，让这些线程去干本该线程池干的活，极端情况下会拖慢整个 Web 容器。


---

## 03 AQS 到底解决了什么 · AqsMutexDemo

```bash
cd code && java AqsMutexDemo.java
```

### 手写一把锁，只需要两个方法

```java
static class Sync extends AbstractQueuedSynchronizer {
    protected boolean tryAcquire(int acquires) {      // 「怎么算抢到」
        if (compareAndSetState(0, 1)) { setExclusiveOwnerThread(...); return true; }
        return false;   // false → AQS 自动入队 + park，不用你管
    }
    protected boolean tryRelease(int releases) {      // 「怎么算释放」
        setExclusiveOwnerThread(null);
        setState(0);    // 只有持锁线程能走到这，直接写即可
        return true;    // true → AQS 自动 unpark 队头，不用你管
    }
}
```

### 实测输出

```
手写 Mutex：只实现了 tryAcquire / tryRelease 两个方法（各约 5 行）

════ 5 个线程抢同一把锁，看 AQS 队列变化 ════
[观察] 此刻 1 人持锁，AQS 同步队列长度 = 4（4 个线程在队列里 park）
[观察] 这 4 个线程不消耗 CPU —— 状态是 WAITING (parking)，不是自旋
t2 拿到锁（AQS队列剩余=3）
t3 拿到锁（AQS队列剩余=2）
t4 拿到锁（AQS队列剩余=1）
t5 拿到锁（AQS队列剩余=0）
```

### 一句话本质

> AQS = 把「排队（CLH 双向队列）+ 阻塞（`LockSupport.park`）+ 唤醒（unpark 队头）」抽成模板方法。
> 子类只回答两个问题：**state 怎么变算抢到，怎么变算释放。**

不用 AQS 的话，你自己得手写：抢不到锁的线程挂哪、释放时唤醒谁还要防插队竞态、线程被中断怎么出队（否则队列泄漏）。这些都是 `acquire` / `release` 里已经写好的。

### state 语义差异 = AQS 家族

| 类 | state 含义 | 特性 |
|---|---|---|
| `ReentrantLock` | 重入次数 | 可重入：持有者再 CAS 可过 |
| `Semaphore` | 剩余许可数 | 多个线程可同时通过 |
| `CountDownLatch` | 倒计数 | 到 0 全放行，不可回填 |
| `ReentrantReadWriteLock` | 高 16 位读计数 / 低 16 位写计数 | 读写分离 |

### 为什么业务 code 遇不到

你天天在被 AQS 保护 —— `LinkedBlockingQueue.take()` 内部就是锁 + 条件队列。但**只有写中间件、自定义限流/同步工具时才需要继承 AQS**。所以这道题本质考的是「你能不能不背结论、讲清抽象解决了什么重复劳动」。

---

## 04 线程池与 JVM 是什么关系 · ThreadStackOom / ThreadLocalLeak

这是这三件事里最容易被忽略的一环：**线程池和 JVM 不是两个独立话题，它们在三个地方硬碰硬。**

### 先定层级

```
操作系统  ← pthread_create 真正创建的是内核线程
   ↑
JVM      ← Thread 对象、虚拟机栈（-Xss）、GC Root
   ↑
线程池    ← 只是「线程的复用管理器」，不创造任何新东西
```

一句话：**线程池里的每一个 worker，就是一个普普通通的 `Thread`**。线程池帮你省掉的只是 `new Thread()` 的开销，它省不掉这个线程要占的 JVM 资源。

所以 `jstack` 里那些 `pool-1-thread-1`、`http-nio-8080-exec-1`，栈底永远长这样：

```
at java.util.concurrent.ThreadPoolExecutor.runWorker(ThreadPoolExecutor.java:1136)
at java.util.concurrent.ThreadPoolExecutor$Worker.run(ThreadPoolExecutor.java:635)
```

---

### 交界一：线程栈在【堆外】，只算 `-Xmx` 会算错总内存

每个线程一个虚拟机栈，大小由 `-Xss` 决定（JDK 17 在 x86 默认 1MB、ARM 上可能不同）。这块内存**不在堆里**，`jmap`/`GC.class_histogram` 一概看不到。

**实测**：[`ThreadStackOom.java`](code/ThreadStackOom.java)，`java -Xss8m -Xmx128m`

```
线程数=4000   栈共约=32000MB  堆used= 13MB  RSS=291MB

[pthread_create failed (EAGAIN) for attributes: stacksize: 8192k]
创建到第 4066 个线程时失败
  java.lang.OutOfMemoryError: unable to create native thread:
        possibly out of memory or process/resource limits reached
  此时线程栈共约 32528MB，而堆上限只有 128MB
```

三个要点，每个都能单独当面试题：

1. **报错是 `unable to create native thread`，不是 `Java heap space`** —— 因为要的是堆外资源和 OS 线程名额，跟 `-Xmx` 一点关系都没有。看到这个错误，先查线程数，不要加堆。
2. **堆只用了 13MB，进程却吃掉 291MB RSS** —— 差额就是栈 + Metaspace + 代码段 + 直接内存。线上「堆设 2G，容器却被 OOM Killer 杀了」经常是这个原因。
3. **栈是惰性提交的**：`4000 × 8MB = 32GB` 预留，但 RSS 只有 291MB —— 只有真正 touch 到的栈页才占物理内存。所以 `线程数 × Xss` 是「虚拟内存上限」，不是实际占用。
4. 最终失败的直接原因可以有两个：**栈内存不够**，或**OS 线程数限制**（这里是 macOS 的 `pthread_create EAGAIN`。Linux 上是 `/proc/sys/kernel/threads-max`、`ulimit -u`、`nproc`、cgroup pids.max）。

**排查套路**：

```bash
ulimit -u                          # 系统允许的进程/线程数
jstack <pid> | grep -c '^"'        # 当前线程数
jcmd <pid> Thread.print | grep -o 'pool-[0-9]*-thread' | sort -u | wc -l
```

---

### 交界二：线程的生命周期决定 ThreadLocalMap 的生命周期

`ThreadLocal` 的值存在哪？存在 `Thread` 对象的 `threadLocals` 字段里：

```
Thread 对象（在堆里）
   └── ThreadLocalMap
          └── Entry(弱引用 key = ThreadLocal, 强引用 value = 你的对象)
```

于是：

| 线程类型 | 线程死亡 | ThreadLocal 的值 |
|---|---|---|
| `new Thread()` 用完就结束 | 线程对象变成垃圾 | value 一起被回收 ✅ |
| **线程池的 worker** | **永不销毁（复用）** | **value 一直被强引用着** ❌ |

**实测**：[`ThreadLocalLeak.java`](code/ThreadLocalLeak.java)，4 个线程各存 8MB

```
对照组（局部变量，跑完 4×8MB）：GC 后 used = 3MB
  → 局部变量随任务结束变成垃圾，GC 正常回收

实验组（ThreadLocal 存 8MB，不 remove）：GC 后 used = 39MB
  → 涨了 36MB，且 Full GC 收不掉

════ 现在把线程池关掉，再看一次 ════
线程池关闭后：GC 后 used = 3MB（掉了 36MB）
```

**最后那行是最有说服力的**：线程池一关，36MB 立刻回来 —— 说明这 36MB 的唯一持有者就是那 4 个 worker 线程。

所以 `ThreadLocal` 泄漏的准确表述是：

> 不是「ThreadLocal 会泄漏」，而是「**线程池的线程活得太久，任何挂在线程上的东西都活得一样久**」。
> 修复永远是 `try { ... } finally { tl.remove(); }`，Web 容器和 Tomcat 自己都这么干。

顺带一条：`InheritableThreadLocal` 在线程池里**几乎必然出错** —— 它只在 `new Thread` 时把父线程的值复制给子线程，线程池的线程是提前创建好的，复制时机早就过了。阿里 `TransmittableThreadLocal` 就是为了解决这个。

---

### 交界三：活着的线程是 GC Root

JVM 判定对象存活，从 GC Roots 出发做可达性分析，**线程栈里引用的对象、活着的 Thread 对象本身，都是 GC Root**。

含义很直接：**只要 worker 线程还活着，它栈上正在跑的局部变量、它在 ThreadLocal 里存的东西、它持有的连接池对象，全都不可回收。**

这也解释了第 19 篇那个接口变慢的现场：7 个线程 BLOCKED 在锁上时，它们栈里持有的所有对象都被 GC 视为存活 —— **线程堵住不只是变慢，还会推高内存**。

---

### 另外三条软交界（容易被追问的）

**① GC 停顿会冻结所有线程，线程池调多大都没用**

STW 期间所有 Java 线程停在安全点，包括线程池里全部 worker。所以：

- 一次 Full GC 停 2 秒 = 所有接口整体 +2 秒延迟
- 这时候加线程数、加机器都没用，**只能治 GC**

这也是为什么「接口变慢」的排查必须先看 `jstat`，排除掉 GC 才轮到看线程。

**② TLAB：线程越多，Eden 里的碎片越多**

每个线程在 Eden 有一块私有分配缓冲（TLAB，约 1% Eden）。线程池开 500 个线程，就是 500 块 TLAB —— 小对象分配很快，但 Eden 的有效利用率下降、更容易提前触发 Minor GC。

结论：**线程数不是越大越好**，除了上下文切换，还有 TLAB 碎片和栈内存的代价。

**③ 线程池存在的根本原因，就是 `pthread_create` 很贵**

创建线程要：`mmap` 分配栈（虚拟地址空间）→ 内核创建 task_struct → 加入调度队列。实测这个成本在微秒到几十微秒级，QPS 上万时就是灾难。

这就是第 02 节那个「为什么要先入队、而不是先扩到 max」的**同一层原因** —— 扩容很贵，能不相加就不加。前后两节在这里闭环了。

---

### JVM 参数 × 线程池 对照表

| 你要控制的东西 | 对应参数 / API | 说明 |
|---|---|---|
| 单线程栈大小 | `-Xss1m` | 线程数 × Xss = 栈的虚拟内存占用 |
| 线程数上限 | 池的 `maximumPoolSize` | 还要受 OS 的 `ulimit -u` / `pids.max` 限制 |
| 堆内存 | `-Xmx` | **和线程数无关**，别拿它当线程数的预算 |
| Metaspace | `-XX:MaxMetaspaceSize` | 大量动态代理/CGLIB 类时容易涨 |
| 直接内存 | `-XX:MaxDirectMemorySize` | Netty、NIO 用 |
| 看到线程池线程 | `jstack` / `jcmd Thread.print` | `pool-N-thread-M`、`http-nio-*` |
| 线程数突增告警 | `jcmd Thread.print \| grep -c '^"'` | 配合监控采集 |

### 面试话术

> 线程池和 JVM 的关系是：线程池不创造任何 JVM 概念，每个 worker 就是一个普通 Thread。交界点有三个 —— 一是**栈在堆外**，`-Xss` × 线程数决定堆外内存，所以线上会看到堆才用 13MB、进程 RSS 已经 291MB，极端时报的是 `unable to create native thread` 而不是 heap OOM；二是**线程生命周期决定 ThreadLocalMap 生命周期**，我实测过线程池 4 个线程各存 8MB，Full GC 收不掉，线程池一关立刻回来；三是**活着的线程是 GC Root**，所以线程堵在锁上不只变慢，还会推高内存。另外 GC 停顿会冻结所有 worker，扩容治不了。

---


## 练习

1. 把 `ThreadPoolDemo` 改成 `core=4, queue=4`，**先预测**第几个 task 被拒绝再运行 —— 答对说明真懂了。
2. 把拒绝策略换成 `CallerRunsPolicy`，观察主线程（main）是否开始执行任务、提交速度是否被拖慢。
3. 给 `AqsMutexDemo` 的 `Sync` 加上重入支持（`if (getExclusiveOwnerThread() == current) { setState(getState()+1); return true; }`），对比 `ReentrantLock`。
4. 在 `LockUpgradeDemo` 里加第三个线程再跑，看 `010` 出现的时机是否提前。
5. 想看偏向锁 `101`：换 JDK 8 跑，加 `-XX:+UseBiasedLocking`。
6. `ThreadStackOom` 把 `-Xss` 从 8m 改成 512k，看线程数上限变成多少 —— 验证「栈大小和线程数成反比」。
7. 给 `ThreadLocalLeak` 的每个任务加上 `finally { TL.remove(); }`，确认 GC 后 used 回到对照组水平。
8. 用 `-Xmx64m` 跑 `ThreadLocalLeak` 并把 8MB 改成 32MB，观察是否先堆 OOM —— 对比 `ThreadStackOom` 的 `native thread` OOM，把两种 OOM 分清。

## 对应题目

- 说一下 `synchronized` 的锁升级过程？为什么锁只能升级不能降级？
- 偏向锁为什么在 JDK 15 被废弃了？（撤销成本 + 现代应用几乎总是多线程）
- 线程池提交任务的完整流程？核心线程满了为什么不先扩容而是先入队？
- 为什么阿里规范禁止用 `Executors` 创建线程池？
- 线程池的线程数怎么设？CPU 密集和 IO 密集的区别？
- 四种拒绝策略分别适用什么场景？
- AQS 的原理？为什么 `tryRelease` 用 `setState(0)` 而 `tryAcquire` 要用 CAS？
- 基于 AQS 的有哪些同步器？它们的 state 语义是什么？
- `ReentrantLock` 和 `synchronized` 怎么选？
- 线程池和 JVM 有什么关系？为什么线程池调大后内存反而炸了？
- `OutOfMemoryError: unable to create new native thread` 怎么排查？和 heap OOM 有什么区别？
- 线程池里用 `ThreadLocal` 为什么会内存泄漏？为什么 `new Thread()` 就不会？
- `-Xss` 和 `-Xmx` 是两笔内存吗？线上算 JVM 内存要算几块？
- 为什么 GC 停顿的时候加线程、加机器都没用？
- `InheritableThreadLocal` 在线程池里为什么失效？
