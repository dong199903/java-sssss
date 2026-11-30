/**
 * 交界实验 1：线程池的线程到底吃哪块内存？
 *
 * 结论预告：每个线程一个虚拟机栈，栈在【堆外】，-Xss 决定大小。
 *          堆 dump 里看不到它，只算 -Xmx 会严重低估进程内存。
 *
 * 运行：java -Xss8m -Xmx128m ThreadStackOom.java
 *
 * 看两点：
 *   ① 堆只给了 128MB，却创建了远超 128MB 的线程栈 → 证明栈不算在堆里
 *   ② 最终报的是 OutOfMemoryError: unable to create new native thread
 *      —— 不是 heap space，因为要内存的是 OS 线程栈，不是堆
 */
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

public class ThreadStackOom {

    static final AtomicInteger CREATED = new AtomicInteger();
    static final List<Thread> HOLD = new ArrayList<>();

    public static void main(String[] args) throws Exception {
        long xss = 8;   // 下面用 -Xss8m 跑的，每个线程栈 8MB
        long xmx = 128;

        System.out.printf("堆上限 -Xmx = %dMB    单线程栈 -Xss = %dMB%n", xmx, xss);
        System.out.println("如果栈算在堆里，最多只能创建 " + (xmx / xss) + " 个线程");
        System.out.println("─".repeat(72));

        try {
            while (true) {
                Thread t = new Thread(() -> {
                    try {
                        Thread.sleep(600_000);   // 持有线程，不让它退出
                    } catch (InterruptedException ignored) {
                    }
                }, "holder-" + CREATED.get());
                t.setDaemon(true);
                t.start();
                HOLD.add(t);
                int n = CREATED.incrementAndGet();
                if (n % 100 == 0) {
                    Runtime rt = Runtime.getRuntime();
                    long usedHeap = (rt.totalMemory() - rt.freeMemory()) / 1024 / 1024;
                    System.out.printf("线程数=%-5d  栈共约=%4dMB  堆used=%3dMB  RSS=%dMB%n",
                            n, n * xss, usedHeap, rssMB());
                }
            }
        } catch (OutOfMemoryError e) {
            System.out.println("─".repeat(72));
            System.out.printf("创建到第 %d 个线程时失败%n", CREATED.get());
            System.out.println("  " + e);
            System.out.printf("  此时线程栈共约 %dMB，而堆上限只有 %dMB%n",
                    (long) CREATED.get() * xss, xmx);
            System.out.println();
            System.out.println("★ 注意错误信息是 unable to create new native thread，不是 Java heap space");
            System.out.println("  → 要的是【堆外的栈内存】和【OS 线程名额】，跟 -Xmx 无关");
        }
    }

    /** 读 RSS（进程实际常驻内存），证明内存真的被吃掉了 */
    static long rssMB() {
        try {
            Process p = new ProcessBuilder("ps", "-o", "rss=", "-p",
                    String.valueOf(ProcessHandle.current().pid())).start();
            String s = new String(p.getInputStream().readAllBytes()).trim();
            return Long.parseLong(s) / 1024;
        } catch (Exception e) {
            return -1;
        }
    }
}
