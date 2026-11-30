import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 实验 2：线程池七大参数的真实执行顺序
 *
 * 这是最容易答错的一题。很多人以为顺序是：
 *   core 满 → 扩到 max → 再入队列
 * 真实顺序是：
 *   core 满 → 【先入队列】→ 队列满 → 才扩到 max → 再满 → 拒绝策略
 *
 * 运行：java ThreadPoolDemo.java
 */
public class ThreadPoolDemo {

    static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
        }
    }

    static class NamedFactory implements ThreadFactory {
        private final AtomicInteger n = new AtomicInteger(1);

        @Override
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "worker-" + n.getAndIncrement());
            t.setDaemon(true);
            return t;
        }
    }

    public static void main(String[] args) throws Exception {
        int core = 2, max = 4, queueCap = 2;

        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                core,                       // ① corePoolSize
                max,                        // ② maximumPoolSize
                30, TimeUnit.SECONDS,       // ③ keepAliveTime + ④ unit
                new ArrayBlockingQueue<>(queueCap),  // ⑤ workQueue（有界！）
                new NamedFactory(),         // ⑥ threadFactory
                new ThreadPoolExecutor.AbortPolicy() // ⑦ handler
        );
        pool.allowCoreThreadTimeOut(false);

        System.out.printf("配置：core=%d  max=%d  queue容量=%d  拒绝策略=AbortPolicy%n%n",
                core, max, queueCap);
        System.out.println("提交 10 个任务（每个执行 1.5 秒），看每一步发生了什么：");
        System.out.println("─".repeat(88));
        System.out.printf("%-10s %-12s %-12s %-12s %s%n",
                "提交", "poolSize", "queueSize", "activeCount", "结果 / 说明");
        System.out.println("─".repeat(88));

        for (int i = 1; i <= 10; i++) {
            final int id = i;
            String note;
            try {
                pool.execute(() -> {
                    sleep(1500);
                });
                int ps = pool.getPoolSize();
                int qs = pool.getQueue().size();

                if (ps <= core && qs == 0) {
                    note = "★ 创建【核心线程】";
                } else if (qs <= queueCap && ps <= core) {
                    note = "★ 核心满了 → 【进队列】";
                } else if (ps > core) {
                    note = "★ 队列满了 → 【扩到 max】";
                } else {
                    note = "ok";
                }
                System.out.printf("task%-6d %-12d %-12d %-12d %s%n",
                        id, ps, qs, pool.getActiveCount(), note);
            } catch (RejectedExecutionException e) {
                System.out.printf("task%-6d %-12d %-12d %-12d ✗ 被【拒绝】→ AbortPolicy 抛异常%n",
                        id, pool.getPoolSize(), pool.getQueue().size(), pool.getActiveCount());
            }
            sleep(80);
        }

        System.out.println("─".repeat(88));
        System.out.println();
        System.out.println("════ 从上面能看到的关键事实 ════");
        System.out.println("  1. task1-2：poolSize 涨到 core=2");
        System.out.println("  2. task3-4：poolSize 停在 2，【没有扩容】，而是进了队列（queueSize 1→2）");
        System.out.println("     ← 这一条就是最多人答错的地方！");
        System.out.println("  3. task5-6：队列满(2)了，才扩到 max=4");
        System.out.println("  4. task7+ ：池满 + 队列满 → 触发拒绝策略");
        System.out.println();

        System.out.println("════ 对照实验：无界队列会让 max 彻底失效 ════");
        ThreadPoolExecutor bad = new ThreadPoolExecutor(
                2, 100, 30, TimeUnit.SECONDS,
                new java.util.concurrent.LinkedBlockingQueue<>(),  // ← 无界，容量=Integer.MAX_VALUE
                new NamedFactory(),
                new ThreadPoolExecutor.AbortPolicy());
        for (int i = 1; i <= 1000; i++) {
            bad.execute(() -> sleep(3000));
        }
        System.out.printf("  提交 1000 个任务后：poolSize=%d（永远到不了 max=100）  queueSize=%d%n",
                bad.getPoolSize(), bad.getQueue().size());
        System.out.println("  说明：这就是阿里规范禁止 Executors.newFixedThreadPool 的原因 ——");
        System.out.println("        队列无界 → maxPoolSize 和拒绝策略全都用不上 → 任务无限堆积 → OOM");
        bad.shutdownNow();
        pool.shutdownNow();
    }
}
