/**
 * 场景 3：接口突然变慢怎么定位
 *
 * 模拟最常见的一种：单例上的 synchronized + 锁内做慢操作（DB / 远程调用）。
 * 表现：单次耗时没变，但 P99 从 200ms 涨到十几秒；CPU 不高、GC 也正常。
 *
 * 运行：java SlowApi.java
 *
 * 抓现场：jcmd <PID> Thread.print | grep -c BLOCKED      # 一堆线程堵在同一把锁上
 */
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public class SlowApi {

    // ★ 单例对象 —— 所有请求共用一把锁
    static final Object LOCK = new Object();

    // 模拟 Tomcat 的 8 个工作线程
    static final AtomicInteger SEQ = new AtomicInteger(1);
    static final AtomicInteger DONE = new AtomicInteger();

    static final ThreadPoolExecutor TOMCAT = new ThreadPoolExecutor(
            8, 8, 60, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(),
            r -> {
                Thread t = new Thread(r, "http-nio-" + SEQ.getAndIncrement());
                return t;
            });

    public static void main(String[] args) throws Exception {
        long pid = ProcessHandle.current().pid();
        System.out.println("PID = " + pid + "   工作线程数 = 8   单次锁内耗时 = 1000ms");
        System.out.println("抓现场：jcmd " + pid + " Thread.print | grep -c BLOCKED");
        System.out.println("─".repeat(72));

        int total = 60;
        long t0 = System.currentTimeMillis();
        for (int i = 1; i <= total; i++) {
            final int reqId = i;
            TOMCAT.execute(() -> handle(reqId, t0));
        }

        System.out.println("已提交 " + total + " 个请求，理论耗时 = 60/8 × 1s ≈ 7.5s");
        System.out.println("但如果所有请求串行排队，耗时 = 60 × 1s = 60s\n");

        // 边等边报进度，方便这一刻抓 jstack
        while (DONE.get() < total) {
            Thread.sleep(2000);
            int blocked = (int) Thread.getAllStackTraces().keySet().stream()
                    .filter(t -> t.getState() == Thread.State.BLOCKED).count();
            System.out.printf("  进度 %d/%d   当前 BLOCKED 线程数 = %d%n",
                    DONE.get(), total, blocked);
        }
        long cost = System.currentTimeMillis() - t0;
        System.out.println("─".repeat(72));
        System.out.println("全部完成，总耗时 = " + cost + "ms");
        System.out.println("结论：不是 CPU 问题、不是 GC 问题，是【锁把并发串行化了】");
        TOMCAT.shutdownNow();
    }

    static void handle(int reqId, long t0) {
        long rt;
        synchronized (LOCK) {          // ← 罪魁：这把锁让 8 个线程退化成 1 个
            sleep(1000);               // 锁内做了 DB 查询 / 远程调用
        }
        rt = System.currentTimeMillis() - t0;
        int n = DONE.incrementAndGet();
        if (n <= 3 || n == 30 || n == 60) {
            System.out.printf("  请求#%-3d 完成  RT=%dms%n", reqId, rt);
        }
    }

    static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
